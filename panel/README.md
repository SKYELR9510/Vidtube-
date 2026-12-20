# Panel de enlaces de Vidtube

Página web con contraseña para agregar enlaces a películas y series. La app Vidtube los lee
y los muestra en cada ficha («Tus enlaces → Del panel») y en la fila «En tu panel».

## Instalar (SiteGround u otro hosting con PHP 8 y MySQL)

1. **Base de datos:** Site Tools → MySQL → crea una base de datos y un usuario con todos los permisos.
2. **Subir archivos:** Site Tools → File Manager → `public_html` → crea la carpeta `vidtube-panel`
   y sube: `index.php`, `api.php`, `lib.php`, `panel.js`, `.htaccess`, `config.example.php`.
3. **Configurar:** copia `config.example.php` como `config.php` y completa:
   - `db_dsn`, `db_user`, `db_pass` (de la base del paso 1).
   - `api_key`: una clave larga y secreta (mínimo 24 caracteres).
   - `tmdb_token`: el token de TMDB.
4. **Contraseña:** abre `https://TU-DOMINIO/vidtube-panel/`, escribe tu contraseña en
   «Generar hash», copia el resultado en `admin_password_hash` de `config.php` y recarga.
5. **App:** Vidtube → Configuración → Películas → *Panel de enlaces*: dirección
   `https://TU-DOMINIO/vidtube-panel/` y la misma `api_key`. Toca «Guardar y probar».
   (O guárdalas como secretos `VIDTUBE_PANEL_URL` y `VIDTUBE_PANEL_KEY` en GitHub para que vengan incluidas.)

La tabla `vt_links` se crea sola la primera vez.

## Cuentas y sincronización (opcional)

Con esto cada persona tiene su usuario y contraseña de Vidtube, y su historial, suscripciones, «Ver más tarde»,
👍/👎, dónde se quedó en cada video y búsquedas son los mismos en todos sus dispositivos. Si pierde el celular,
entra en otro y lo recupera todo.

1. **Sube** (o reemplaza) estos archivos en la carpeta del panel: `cuenta.php`, `cuentas_lib.php`, `index.php`, `lib.php`, `.htaccess`.
2. **config.php:** agrega `'allow_signup' => false,` (ver `config.example.php`).
   - `false`: solo tú creas las cuentas, desde el panel → **Usuarios**.
   - `true`: cualquiera con la app puede crearse una cuenta desde Configuración → Cuenta.
3. Las tablas (`vt_users`, `vt_sessions`, `vt_sync`, `vt_fails`) se crean solas la primera vez.
4. En el panel → **Usuarios** creas cuentas, cambias contraseñas, cierras sesiones, desactivas o borras cuentas.
   Si alguien olvida su contraseña, se la cambias ahí (no hay correo de recuperación).

Detalles: las contraseñas se guardan cifradas (bcrypt); cada dispositivo recibe una sesión propia que puedes cerrar;
8 intentos fallidos bloquean ese usuario 15 minutos; la app usa la misma `api_key` para hablar con el panel.
El historial de cada persona queda en tu servidor: avísales y deja que borren su cuenta desde la app si quieren.

## Seguridad
- Solo HTTPS; `config.php` y `lib.php` no se pueden abrir desde el navegador (`.htaccess`).
- Contraseña con hash, 5 intentos fallidos = 10 minutos de espera, protección CSRF en todos los formularios.
- Solo se aceptan enlaces `http/https`. La app solo lee (no puede modificar nada del panel).
