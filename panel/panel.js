// Pide confirmación antes de borrar un enlace.
document.querySelectorAll('form.confirm-delete').forEach(function (f) {
  f.addEventListener('submit', function (e) {
    if (!window.confirm('¿Borrar este enlace?')) e.preventDefault();
  });
});

// Al enviar un formulario, su botón queda «ocupado» (rueda de carga) para que se vea que algo
// pasa y no se envíe dos veces. Si se canceló (p. ej. la confirmación de borrar), no hace nada.
document.addEventListener('submit', function (e) {
  if (e.defaultPrevented) return;
  var f = e.target;
  var b = e.submitter || f.querySelector('button:not([type=button])');
  if (!b) return;
  setTimeout(function () { b.setAttribute('aria-busy', 'true'); }, 0);
});
// Al volver con «Atrás» el navegador puede mostrar la página guardada: se quita el estado ocupado
window.addEventListener('pageshow', function () {
  document.querySelectorAll('[aria-busy=true]').forEach(function (b) { b.removeAttribute('aria-busy'); });
});

// Pósters y logos: el esqueleto se quita cuando la imagen terminó de cargar (o falló)
document.querySelectorAll('.poster img, .res img, .chcard .logo img').forEach(function (img) {
  var done = function () { img.classList.add('ok'); };
  if (img.complete) done(); else { img.addEventListener('load', done); img.addEventListener('error', done); }
});
