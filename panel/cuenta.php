<?php
declare(strict_types=1);
require __DIR__ . '/lib.php';
require __DIR__ . '/cuentas_lib.php';

// Cuentas y sincronización para las apps de Vidtube.
//   POST cuenta.php?a=registro  {key, username, password, device}  → {token, username}
//   POST cuenta.php?a=entrar    {key, username, password, device}  → {token, username}
//   POST cuenta.php?a=sync      (Authorization: Bearer TOKEN) {since, changes:[{kind,key,data,ts,deleted}]}
//                               → {cursor, more, changes:[…]}
//   POST cuenta.php?a=salir     (Authorization) → cierra esta sesión
//   POST cuenta.php?a=borrar    (Authorization) {password} → borra la cuenta y sus datos
//   POST cuenta.php?a=clave     (Authorization) {old, new} → cambia la contraseña
header('X-Content-Type-Options: nosniff');

if (($_SERVER['REQUEST_METHOD'] ?? '') !== 'POST') json_out(405, ['error' => 'Método no permitido']);
$raw = file_get_contents('php://input', false, null, 0, 3 * 1024 * 1024 + 1);
if ($raw === false || strlen($raw) > 3 * 1024 * 1024) json_out(413, ['error' => 'Envío demasiado grande']);
$in = json_decode($raw, true);
if (!is_array($in)) json_out(400, ['error' => 'Envío no válido']);

$c = cfg();
$pdo = db();
accounts_schema($pdo);
$a = (string)($_GET['a'] ?? '');

/** La clave general de la app (la misma de api.php) evita que cualquiera use el servidor. */
function require_app_key(array $in, array $c): void {
    $api = (string)($c['api_key'] ?? '');
    $key = (string)($in['key'] ?? ($_SERVER['HTTP_X_VIDTUBE_KEY'] ?? ''));
    if (strlen($api) < 24 || starts_with($api, 'CAMBIA_ESTO') || !hash_equals($api, $key)) {
        usleep(300000);
        json_out(401, ['error' => 'Clave de la app incorrecta']);
    }
}

try {
    switch ($a) {
        case 'registro': {
            require_app_key($in, $c);
            if (empty($c['allow_signup'])) json_out(403, ['error' => 'Las cuentas nuevas las crea el administrador.']);
            $u = clean_username((string)($in['username'] ?? ''));
            if ($u === null) json_out(400, ['error' => 'Usuario: 3 a 30 caracteres (letras, números, punto, guion).']);
            $p = (string)($in['password'] ?? '');
            if ($prob = password_problem($p)) json_out(400, ['error' => $prob]);
            $st = $pdo->prepare('SELECT 1 FROM vt_users WHERE username = ?');
            $st->execute([$u]);
            if ($st->fetchColumn()) json_out(409, ['error' => 'Ese usuario ya existe.']);
            $id = create_user($pdo, $u, $p);
            json_out(200, ['token' => open_session($pdo, $id, (string)($in['device'] ?? '')), 'username' => $u]);
        }
        case 'entrar': {
            require_app_key($in, $c);
            $u = clean_username((string)($in['username'] ?? ''));
            $p = (string)($in['password'] ?? '');
            if ($u === null || $p === '') json_out(400, ['error' => 'Escribe tu usuario y contraseña.']);
            if (fails_locked($pdo, $u)) json_out(429, ['error' => 'Demasiados intentos. Espera 15 minutos.']);
            $st = $pdo->prepare('SELECT id, pass_hash, disabled FROM vt_users WHERE username = ?');
            $st->execute([$u]);
            $r = $st->fetch();
            // Siempre se compara contra un hash real, exista o no el usuario (misma demora)
            $hash = $r ? (string)$r['pass_hash'] : password_hash('no-existe', PASSWORD_DEFAULT);
            $ok = password_verify($p, $hash) && $r && (int)$r['disabled'] === 0;
            if (!$ok) {
                fails_add($pdo, $u);
                usleep(400000);
                json_out(401, ['error' => 'Usuario o contraseña incorrectos.']);
            }
            fails_clear($pdo, $u);
            json_out(200, ['token' => open_session($pdo, (int)$r['id'], (string)($in['device'] ?? '')), 'username' => $u]);
        }
        case 'sync': {
            $user = session_user($pdo);
            if (!$user) json_out(401, ['error' => 'Sesión vencida. Vuelve a entrar.']);
            $changes = $in['changes'] ?? [];
            if (!is_array($changes) || count($changes) > SYNC_MAX_PUSH) json_out(400, ['error' => 'Demasiados cambios en un envío.']);
            $applied = $changes ? sync_push($pdo, $user['id'], $changes) : 0;
            if (!empty($in['nopull'])) json_out(200, ['cursor' => 0, 'more' => false, 'applied' => $applied, 'changes' => []]);
            [$out, $cursor, $more] = sync_pull($pdo, $user['id'], max(0, (int)($in['since'] ?? 0)));
            json_out(200, ['cursor' => $cursor, 'more' => $more, 'applied' => $applied, 'changes' => $out]);
        }
        case 'salir': {
            $user = session_user($pdo);
            if ($user) $pdo->prepare('DELETE FROM vt_sessions WHERE id = ?')->execute([$user['session']]);
            json_out(200, ['ok' => true]);
        }
        case 'clave': {
            $user = session_user($pdo);
            if (!$user) json_out(401, ['error' => 'Sesión vencida. Vuelve a entrar.']);
            $st = $pdo->prepare('SELECT pass_hash FROM vt_users WHERE id = ?');
            $st->execute([$user['id']]);
            if (!password_verify((string)($in['old'] ?? ''), (string)$st->fetchColumn())) { usleep(400000); json_out(403, ['error' => 'La contraseña actual no es correcta.']); }
            $new = (string)($in['new'] ?? '');
            if ($prob = password_problem($new)) json_out(400, ['error' => $prob]);
            $pdo->prepare('UPDATE vt_users SET pass_hash = ? WHERE id = ?')->execute([password_hash($new, PASSWORD_DEFAULT), $user['id']]);
            // Las demás sesiones se cierran; esta sigue abierta
            $pdo->prepare('DELETE FROM vt_sessions WHERE user_id = ? AND id <> ?')->execute([$user['id'], $user['session']]);
            json_out(200, ['ok' => true]);
        }
        case 'borrar': {
            $user = session_user($pdo);
            if (!$user) json_out(401, ['error' => 'Sesión vencida. Vuelve a entrar.']);
            $st = $pdo->prepare('SELECT pass_hash FROM vt_users WHERE id = ?');
            $st->execute([$user['id']]);
            if (!password_verify((string)($in['password'] ?? ''), (string)$st->fetchColumn())) { usleep(400000); json_out(403, ['error' => 'La contraseña no es correcta.']); }
            delete_user($pdo, $user['id']);
            json_out(200, ['ok' => true]);
        }
        default:
            json_out(404, ['error' => 'No existe']);
    }
} catch (Throwable $e) {
    json_out(500, ['error' => 'Error del servidor']);
}
