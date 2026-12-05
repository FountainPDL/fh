'use strict';
// The only things the page is allowed to ask the app to do.
const { contextBridge, ipcRenderer } = require('electron');

const call = (ch) => (...a) => ipcRenderer.invoke(ch, ...a);

contextBridge.exposeInMainWorld('fh', {
  loadStore: () => ipcRenderer.sendSync('store:load'),
  saveStore: (obj) => ipcRenderer.sendSync('store:save', obj),
  info: call('app:info'),
  setMediaHeaders: call('media:headers'),
  resolve: call('stream:resolve'),
  findSubs: call('subs:find'),
  pickSubs: call('subs:pick'),
  saveSubsFor: call('subs:saveFor'),
  readSubsFor: call('subs:readFor'),
  removeSubsFor: call('subs:removeFor'),
  openEmbed: call('embed:open'),
  openExternal: call('shell:external'),
  savePoster: call('poster:save'),
  exportBackup: call('backup:export'),
  importBackup: call('backup:import'),
  pickDir: call('dir:pick'),
  checkUpdate: call('update:check'),
  dl: {
    list: call('dl:list'),
    start: call('dl:start'),
    cancel: call('dl:cancel'),
    remove: call('dl:remove'),
    show: call('dl:show'),
    exists: call('dl:exists'),
    onUpdate: (fn) => ipcRenderer.on('dl:update', (e, item) => fn(item))
  },
  dirSize: call('fs:dirsize'),
  openPath: call('fs:open')
});
