'use strict';
// The only things the page is allowed to ask the app to do.
const { contextBridge, ipcRenderer } = require('electron');

const call = (ch) => (...a) => ipcRenderer.invoke(ch, ...a);

contextBridge.exposeInMainWorld('fh', {
  loadStore: () => ipcRenderer.sendSync('store:load'),
  saveStore: (obj) => ipcRenderer.sendSync('store:save', obj),
  info: call('app:info'),
  errlog: { add: call('errlog:add'), get: call('errlog:get'), clear: call('errlog:clear') },
  offline: { get: call('offline:get'), set: call('offline:set'), pin: call('offline:pin'), clear: call('offline:clear'), size: call('offline:size') },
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
  downloadUpdate: call('update:download'),
  runUpdate: call('update:run'),
  onUpdateProgress: (fn) => ipcRenderer.on('update:progress', (e, d) => fn(d)),
  dl: {
    list: call('dl:list'),
    start: call('dl:start'),
    cancel: call('dl:cancel'),
    remove: call('dl:remove'),
    show: call('dl:show'),
    exists: call('dl:exists'),
    onUpdate: (fn) => ipcRenderer.on('dl:update', (e, item) => fn(item))
  },
  anime: {
    sites: call('anime:sites'), series: call('anime:series'), stream: call('anime:stream'), sitesFor: call('anime:sitesFor'), labels: call('anime:labels'),
    forget: call('anime:forget'), countCached: call('anime:countCached'), countStart: call('anime:countStart'), countStop: call('anime:countStop'),
    onCount: (fn) => ipcRenderer.on('anime:count', (e, c) => fn(c))
  },
  adult: { latest: call('adult:latest'), search: call('adult:search'), recall: call('adult:recall') },
  onToast: (fn) => ipcRenderer.on('toast', (e, m) => fn(m)),
  keepAwake: call('power:keepAwake'),
  notify: call('app:notify'),
  clearCache: call('app:clearCache'),
  dirSize: call('fs:dirsize'),
  openPath: call('fs:open')
});
