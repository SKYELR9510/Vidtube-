<?php
declare(strict_types=1);

// Cuentas y sincronización de Vidtube. No se abre directamente (lo bloquea .htaccess).
if (preg_match('~cuentas_lib\.php$~', $_SERVER['SCRIPT_FILENAME'] ?? '')) { http_response_code(404); exit; }

/** Tipos de datos que se sincronizan. Cualquier otro se rechaza. */
const SYNC_KINDS = ['sub', 'hist', 'later', 'like', 'dislike', 'pos', 'search', 'speed'];
const SYNC_MAX_ITEM_BYTES = 6000;      // un elemento (un video, un canal…)
const SYNC_MAX_PER_USER = 20000;       // elementos por cuenta
const SYNC_MAX_PUSH = 1500;            // cambios por envío
const SESSION_DAYS = 400;

function accounts_schema(PDO $pdo): void {
    $flag = __DIR__ . '/.schema-cuentas-v1-' . substr(md5((string)cfg()['db_dsn']), 0, 12);
    if (is_file($flag)) return;
    $sqlite = starts_with((string)cfg()['db_dsn'], 'sqlite:');
    $pdo->exec($sqlite
        ? "CREATE TABLE IF NOT EXISTS vt_users (
             id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE, pass_hash TEXT NOT NULL,
             created_at TEXT NOT NULL, last_seen TEXT NULL, disabled INTEGER NOT NULL DEFAULT 0)"
        : "CREATE TABLE IF NOT EXISTS vt_users (
             id INT AUTO_INCREMENT PRIMARY KEY, username VARCHAR(30) NOT NULL UNIQUE, pass_hash VARCHAR(255) NOT NULL,
             created_at DATETIME NOT NULL, last_seen DATETIME NULL, disabled TINYINT NOT NULL DEFAULT 0
           ) DEFAULT CHARSET=utf8mb4");
    $pdo->exec($sqlite
        ? "CREATE TABLE IF NOT EXISTS vt_sessions (
             id INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, token_hash TEXT NOT NULL UNIQUE,
             device TEXT NOT NULL, created_at TEXT NOT NULL, last_used TEXT NOT NULL)"
        : "CREATE TABLE IF NOT EXISTS vt_sessions (
             id INT AUTO_INCREMENT PRIMARY KEY, user_id INT NOT NULL, token_hash CHAR(64) NOT NULL UNIQUE,
             device VARCHAR(60) NOT NULL, created_at DATETIME NOT NULL, last_used DATETIME NOT NULL,
             INDEX idx_user (user_id)
           ) DEFAULT CHARSET=utf8mb4");
    // seq crece con cada cambio: cada dispositivo pide «lo que pasó después de seq N»
    $pdo->exec($sqlite
        ? "CREATE TABLE IF NOT EXISTS vt_sync (
             seq INTEGER PRIMARY KEY AUTOINCREMENT, user_id INTEGER NOT NULL, kind TEXT NOT NULL, item_key TEXT NOT NULL,
             data TEXT NOT NULL, ts INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0,
             UNIQUE (user_id, kind, item_key))"
        : "CREATE TABLE IF NOT EXISTS vt_sync (
             seq BIGINT AUTO_INCREMENT PRIMARY KEY, user_id INT NOT NULL, kind VARCHAR(10) NOT NULL, item_key VARCHAR(190) NOT NULL,
             data MEDIUMTEXT NOT NULL, ts BIGINT NOT NULL, deleted TINYINT NOT NULL DEFAULT 0,
             UNIQUE KEY uq_item (user_id, kind, item_key)
           ) DEFAULT CHARSET=utf8mb4");
    $pdo->exec($sqlite
        ? "CREATE TABLE IF NOT EXISTS vt_fails (k TEXT PRIMARY KEY, n INTEGER NOT NULL, t INTEGER NOT NULL)"
        : "CREATE TABLE IF NOT EXISTS vt_fails (k CHAR(64) PRIMARY KEY, n INT NOT NULL, t BIGINT NOT NULL) DEFAULT CHARSET=utf8mb4");
    @touch($flag);
}

function json_out(int $code, array $body): void {
    http_response_code($code);
    header('Content-Type: application/json; charset=utf-8');
    header('Cache-Control: no-store');
    echo json_encode($body, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

/** Nombre de usuario válido: 3–30 caracteres, minúsculas, números, punto, guion y guion bajo. */
function clean_username(string $u): ?string {
    $u = strtolower(trim($u));
    return preg_match('/^[a-z0-9][a-z0-9._-]{2,29}$/', $u) ? $u : null;
}

/** Contraseña: mínimo 8 caracteres y como máximo 72 bytes (límite de bcrypt). */
function password_problem(string $p): ?string {
    if (mb_strlen($p) < 8) return 'La contraseña debe tener al menos 8 caracteres.';
    if (strlen($p) > 72) return 'La contraseña es demasiado larga (máximo 72 caracteres).';
    return null;
}

/** Freno contra adivinar contraseñas: 8 fallos en 15 minutos bloquean ese usuario desde esa red. */
function fail_key(string $username): string {
    return hash('sha256', $username . '|' . ($_SERVER['REMOTE_ADDR'] ?? ''));
}
function fails_locked(PDO $pdo, string $username): bool {
    $st = $pdo->prepare('SELECT n, t FROM vt_fails WHERE k = ?');
    $st->execute([fail_key($username)]);
    $r = $st->fetch();
    return $r && (int)$r['n'] >= 8 && time() - (int)$r['t'] < 900;
}
function fails_add(PDO $pdo, string $username): void {
    $k = fail_key($username);
    $st = $pdo->prepare('SELECT n, t FROM vt_fails WHERE k = ?');
    $st->execute([$k]);
    $r = $st->fetch();
    if ($r && time() - (int)$r['t'] < 900) {
        $pdo->prepare('UPDATE vt_fails SET n = n + 1, t = ? WHERE k = ?')->execute([time(), $k]);
    } else {
        $pdo->prepare('DELETE FROM vt_fails WHERE k = ?')->execute([$k]);
        $pdo->prepare('INSERT INTO vt_fails (k, n, t) VALUES (?, 1, ?)')->execute([$k, time()]);
    }
}
function fails_clear(PDO $pdo, string $username): void {
    $pdo->prepare('DELETE FROM vt_fails WHERE k = ?')->execute([fail_key($username)]);
}

function create_user(PDO $pdo, string $username, string $password): int {
    $pdo->prepare('INSERT INTO vt_users (username, pass_hash, created_at) VALUES (?, ?, ?)')
        ->execute([$username, password_hash($password, PASSWORD_DEFAULT), now()]);
    return (int)$pdo->lastInsertId();
}

/** Crea una sesión para un dispositivo y devuelve el token (solo se guarda su huella). */
function open_session(PDO $pdo, int $userId, string $device): string {
    $token = bin2hex(random_bytes(32));
    $device = trim(mb_substr(preg_replace('/[\x00-\x1F]/', '', $device), 0, 60)) ?: 'Dispositivo';
    $pdo->prepare('INSERT INTO vt_sessions (user_id, token_hash, device, created_at, last_used) VALUES (?, ?, ?, ?, ?)')
        ->execute([$userId, hash('sha256', $token), $device, now(), now()]);
    return $token;
}

/** Usuario de la sesión (cabecera Authorization: Bearer …) o null. */
function session_user(PDO $pdo): ?array {
    $h = (string)($_SERVER['HTTP_AUTHORIZATION'] ?? $_SERVER['REDIRECT_HTTP_AUTHORIZATION'] ?? $_SERVER['HTTP_X_VIDTUBE_TOKEN'] ?? '');
    $tok = preg_match('/^(?:Bearer\s+)?([a-f0-9]{64})$/i', trim($h), $m) ? strtolower($m[1]) : '';
    if ($tok === '') return null;
    $st = $pdo->prepare('SELECT s.id AS sid, s.last_used, u.id, u.username, u.disabled FROM vt_sessions s JOIN vt_users u ON u.id = s.user_id WHERE s.token_hash = ?');
    $st->execute([hash('sha256', $tok)]);
    $r = $st->fetch();
    if (!$r || (int)$r['disabled'] === 1) return null;
    if (strtotime($r['last_used'] . ' UTC') < time() - SESSION_DAYS * 86400) return null;
    $pdo->prepare('UPDATE vt_sessions SET last_used = ? WHERE id = ?')->execute([now(), (int)$r['sid']]);
    $pdo->prepare('UPDATE vt_users SET last_seen = ? WHERE id = ?')->execute([now(), (int)$r['id']]);
    return ['id' => (int)$r['id'], 'username' => (string)$r['username'], 'session' => (int)$r['sid']];
}

/**
 * Recibe los cambios de un dispositivo: gana el más reciente por elemento (ts).
 * Devuelve cuántos se aplicaron.
 */
function sync_push(PDO $pdo, int $userId, array $changes): int {
    $applied = 0;
    // Las lápidas (elementos borrados) muy viejas ya no hacen falta: ningún dispositivo las espera
    $pdo->prepare('DELETE FROM vt_sync WHERE user_id = ? AND deleted = 1 AND ts < ?')
        ->execute([$userId, (time() - 120 * 86400) * 1000]);
    $count = (int)$pdo->query('SELECT COUNT(*) FROM vt_sync WHERE deleted = 0 AND user_id = ' . $userId)->fetchColumn();
    $pdo->beginTransaction();
    try {
        $sel = $pdo->prepare('SELECT ts FROM vt_sync WHERE user_id = ? AND kind = ? AND item_key = ?');
        $del = $pdo->prepare('DELETE FROM vt_sync WHERE user_id = ? AND kind = ? AND item_key = ?');
        $ins = $pdo->prepare('INSERT INTO vt_sync (user_id, kind, item_key, data, ts, deleted) VALUES (?, ?, ?, ?, ?, ?)');
        foreach ($changes as $ch) {
            if (!is_array($ch)) continue;
            $kind = (string)($ch['kind'] ?? '');
            $key = (string)($ch['key'] ?? '');
            $ts = (int)($ch['ts'] ?? 0);
            $deleted = !empty($ch['deleted']) ? 1 : 0;
            if (!in_array($kind, SYNC_KINDS, true) || $key === '' || strlen($key) > 190 || $ts <= 0) continue;
            $data = $deleted ? '{}' : json_encode($ch['data'] ?? new stdClass(), JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
            if ($data === false || strlen($data) > SYNC_MAX_ITEM_BYTES) continue;
            $sel->execute([$userId, $kind, $key]);
            $old = $sel->fetchColumn();
            if ($old !== false && (int)$old >= $ts) continue;     // ya hay algo más reciente
            if ($old === false && !$deleted && $count >= SYNC_MAX_PER_USER) continue;
            $del->execute([$userId, $kind, $key]);
            $ins->execute([$userId, $kind, $key, $data, $ts, $deleted]);
            if ($old === false) $count++;
            $applied++;
        }
        $pdo->commit();
    } catch (Throwable $e) {
        $pdo->rollBack();
        throw $e;
    }
    return $applied;
}

/** Cambios con seq mayor a $since (hasta $limit). Devuelve [cambios, cursor, hayMás]. */
function sync_pull(PDO $pdo, int $userId, int $since, int $limit = 3000): array {
    $st = $pdo->prepare('SELECT seq, kind, item_key, data, ts, deleted FROM vt_sync WHERE user_id = ? AND seq > ? ORDER BY seq LIMIT ' . ($limit + 1));
    $st->execute([$userId, $since]);
    $rows = $st->fetchAll();
    $more = count($rows) > $limit;
    if ($more) array_pop($rows);
    $out = [];
    $cursor = $since;
    foreach ($rows as $r) {
        $cursor = (int)$r['seq'];
        $out[] = ['kind' => $r['kind'], 'key' => $r['item_key'], 'ts' => (int)$r['ts'], 'deleted' => (int)$r['deleted'] === 1,
            'data' => (int)$r['deleted'] === 1 ? new stdClass() : json_decode($r['data'], true)];
    }
    return [$out, $cursor, $more];
}

/** Borra la cuenta y todo lo suyo. */
function delete_user(PDO $pdo, int $userId): void {
    foreach (['vt_sync', 'vt_sessions'] as $t) $pdo->prepare("DELETE FROM $t WHERE user_id = ?")->execute([$userId]);
    $pdo->prepare('DELETE FROM vt_users WHERE id = ?')->execute([$userId]);
}
