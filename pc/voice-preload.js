// Puente de la ventana oculta de búsqueda por voz: recibe órdenes y devuelve lo que escuchó.
const { contextBridge, ipcRenderer } = require('electron');
contextBridge.exposeInMainWorld('vtVoz', {
  onCommand: (fn) => ipcRenderer.on('voz-cmd', (_e, cmd) => fn(cmd)),
  emit: (ev) => ipcRenderer.send('voz-event', ev),
});
