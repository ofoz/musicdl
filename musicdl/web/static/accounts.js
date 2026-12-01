/* 平台凭据留在服务端；浏览器只保存歌单元数据。 */
(() => {
  const panel = document.getElementById('accountSyncPanel');
  if (!panel) return;
  const body = document.getElementById('accountSyncBody');
  const notice = document.getElementById('accountSyncNotice');
  const progress = document.getElementById('accountSyncProgress');
  const kinds = { owned: '自建', collected: '收藏', liked: '我喜欢' };
  let csrf = '', initialized = false, initializing = false, jobTimer, appliedJob = '', activePlatform = '';
  try { appliedJob = localStorage.getItem('soundflow_account_applied_job') || ''; } catch (_) { /* 存储不可用时会在保存结果时报错 */ }
  const views = new Map();
  function message(text, error = false) {
    notice.textContent = text; notice.classList.toggle('text-rose-600', error);
  }
  async function api(path, data) {
    const options = { credentials: 'same-origin', headers: { 'X-SoundFlow-Client': 'web' } };
    if (data !== undefined) {
      options.method = 'POST';
      Object.assign(options.headers, { 'Content-Type': 'application/json', 'X-SoundFlow-CSRF': csrf });
      options.body = JSON.stringify(data);
    }
    const response = await fetch('/api/accounts/' + path, options), result = await response.json();
    if (!response.ok) {
      if (response.status === 401 && (path === 'state' || path.startsWith('job'))) initialized = false;
      throw new Error(result.error || '账号请求失败');
    }
    return result;
  }
  function element(tag, text, cls = '') {
    const node = document.createElement(tag); node.textContent = text; node.className = cls; return node;
  }
  function button(text, action) {
    const node = element('button', text, 'soft-action rounded-xl px-3 py-2 text-xs font-semibold disabled:opacity-50');
    node.type = 'button';
    node.onclick = async () => {
      node.disabled = true;
      try { await action(); } catch (error) { message(error.message, true); }
      finally { node.disabled = false; }
    };
    return node;
  }
  async function cancelQr(view) {
    view.epoch++; clearTimeout(view.timer);
    const id = view.qrId;
    view.qrId = null; view.qr.replaceChildren();
    if (id) await api(`${view.id}/cancel`, { id });
  }
  function catalog(view, list) {
    view.catalog = list; view.directory.replaceChildren();
    if (!list.length) view.directory.append(element('p', '当前目录为空，连接后可读取歌单', 'text-xs text-slate-500'));
    for (const kind of ['liked', 'owned', 'collected']) {
      const entries = list.filter(p => p.kind === kind);
      if (!entries.length) continue;
      view.directory.append(element('p', `${kinds[kind]} · ${entries.length} 张`, 'text-xs font-semibold mt-3 mb-1'));
      for (const playlist of entries) {
        const row = element('label', '', 'flex items-center gap-2 py-1.5 text-xs cursor-pointer');
        const input = document.createElement('input'); input.type = 'checkbox'; input.checked = true; input.value = playlist.id;
        row.append(input, element('span', playlist.name, 'min-w-0 flex-1 break-words'), element('span', playlist.count === null ? '' : `${playlist.count} 首`, 'shrink-0 text-slate-500'));
        view.directory.append(row);
      }
    }
  }
  async function readCatalog(view) {
    message(`正在读取${view.label}的自建、收藏与喜欢歌单…`);
    catalog(view, (await api(`${view.id}/playlists`, {})).playlists);
    message(`${view.label}已读取 ${view.catalog.length} 张歌单，可全选或勾选同步`);
  }
  async function startQr(view) {
    await cancelQr(view);
    const epoch = view.epoch;
    message('正在申请二维码…');
    const qr = await api(`${view.id}/start`, { channel: view.channel?.value || 'qqmusic' });
    if (view.epoch !== epoch || !panel.open) { await api(`${view.id}/cancel`, { id: qr.id }); return; }
    view.qrId = qr.id;
    if (!/^(data:image\/(png|jpeg|webp);base64,|https:\/\/)/.test(qr.image || '')) { await cancelQr(view); throw new Error('平台未返回有效二维码，请重试'); }
    const img = document.createElement('img');
    const qrSize = view.id === 'qishui' ? 320 : 192;
    img.src = qr.image; img.alt = `${view.label}登录二维码`; img.width = qrSize; img.height = qrSize;
    img.className = 'mx-auto max-w-full h-auto rounded-xl bg-white p-2';
    const hint = element('p', qr.hint, 'text-xs text-center mt-2');
    view.qr.replaceChildren(img, hint, button('取消扫码', () => cancelQr(view)));
    message(view.id === 'qishui' ? '请用抖音扫码并确认汽水授权，二维码约五分钟内有效' : '请在官方 App 中确认授权，二维码约三分钟内有效');
    const poll = async () => {
      if (view.epoch !== epoch || !view.qrId) return;
      if (Date.now() > qr.expires_at) { await cancelQr(view); message('二维码已过期，请重新连接'); return; }
      try {
        const result = await api(`${view.id}/poll`, { id: qr.id });
        if (view.epoch !== epoch) return;
        if (result.status === 'connected') {
          view.qrId = null; view.qr.replaceChildren(); view.profile = result.profile;
          view.identity.textContent = `已连接：${result.profile.name}`;
          await readCatalog(view); return;
        }
        if (result.status === 'expired') { await cancelQr(view); message('二维码已失效，请重新连接', true); return; }
        hint.textContent = result.status === 'scanned' ? '已扫码，请在官方 App 中确认' : qr.hint;
      } catch (error) { if (view.epoch !== epoch) return; message(error.message, true); }
      if (view.epoch === epoch && view.qrId) view.timer = setTimeout(poll, 3000);
    };
    view.timer = setTimeout(poll, 2000);
  }
  async function sync(view, ids) {
    if (!ids.length) throw new Error('请先选择需要同步的歌单');
    const result = await api(`${view.id}/sync`, { ids });
    await showJob(result.job);
  }
  async function refresh(view) {
    if (!view.profile) throw new Error('请先连接平台账号');
    const mirrors = getMyPlaylists().filter(p => p.source_key && p.platform === view.id && p.account_id === view.profile.id);
    await readCatalog(view);
    if (!mirrors.length) return;
    const available = new Set(view.catalog.map(p => p.id));
    const ids = mirrors.map(p => p.platform_playlist_id).filter(id => available.has(id));
    if (!ids.length) throw new Error('已同步的歌单不在当前目录中，本地内容已保留');
    await sync(view, [...new Set(ids)]);
    if (ids.length < mirrors.length) message('部分歌单已不在平台目录中，已保留其上次同步内容');
  }
  async function saveResult(force = false) {
    const result = await api('job/result');
    if (!result.job || result.job.status === 'running' || (!force && result.job.id === appliedJob)) return;
    const current = getMyPlaylists();
    for (const playlist of result.playlists.filter(Boolean)) {
      const index = current.findIndex(p => p.source_key === playlist.source_key);
      if (index >= 0) current[index] = playlist; else current.push(playlist);
    }
    if (!saveMyPlaylists(current)) throw new Error('浏览器存储空间不足，请备份并腾出空间后点击“保存同步结果”');
    appliedJob = result.job.id;
    try { localStorage.setItem('soundflow_account_applied_job', appliedJob); } catch (_) { /* 歌单已保存，标记可在下次重试 */ }
    renderMyPlaylistsCards(); refreshRowFavIcons();
  }
  async function showJob(job) {
    clearTimeout(jobTimer); progress.replaceChildren();
    if (!job) return;
    const text = job.status === 'running'
      ? `同步中 ${job.completed}/${job.total} · ${job.current || '准备读取'} · 已读取 ${job.tracks} 首`
      : `${({ completed: '同步完成', partial: '部分歌单未完成', cancelled: '同步已取消', failed: '同步失败', interrupted: '任务因服务重启中断' })[job.status] || job.status} · 成功 ${job.keys.length}/${job.total} 张`;
    progress.append(element('p', text, 'text-xs font-semibold'), element('p', job.error || '', 'text-xs text-rose-600'));
    for (const error of job.errors) progress.append(element('p', `${error.name}：${error.error}`, 'text-xs text-rose-600'));
    if (job.status === 'running') {
      progress.append(button('取消同步', async () => { await api('job/cancel', {}); message('正在取消，当前请求返回后停止；已完成的歌单可保留'); }));
      jobTimer = setTimeout(async () => {
        try { await showJob((await api('job')).job); } catch (error) { message(error.message, true); }
      }, 1500);
    } else {
      progress.append(button('保存同步结果', () => saveResult(true)));
      if (job.id !== appliedJob) { try { await saveResult(); } catch (error) { message(error.message, true); } }
    }
  }
  function selectPlatform(id, focus = false) {
    const selected = views.get(id);
    if (!selected) return;
    const previous = views.get(activePlatform);
    if (previous && previous !== selected) void cancelQr(previous).catch(error => message(error.message, true));
    activePlatform = id;
    for (const view of views.values()) {
      const active = view.id === id;
      view.tab.setAttribute('aria-selected', String(active));
      view.tab.tabIndex = active ? 0 : -1;
      view.section.hidden = !active;
    }
    if (focus) selected.tab.focus();
  }
  function createPlatform(data, tabs) {
    const section = element('section', '', 'rounded-xl border border-emerald-200 p-3 space-y-2');
    const view = { ...data, section, epoch: 0, qrId: null };
    const labels = { netease: '网易云', qq: 'QQ 音乐', kugou: '酷狗', qishui: '汽水' };
    view.tab = element('button', labels[data.id] || data.label, 'account-platform-tab');
    view.tab.type = 'button'; view.tab.id = `account-tab-${data.id}`;
    view.tab.setAttribute('role', 'tab'); view.tab.setAttribute('aria-controls', `account-panel-${data.id}`);
    view.tab.setAttribute('aria-selected', 'false'); view.tab.tabIndex = -1;
    view.tab.onclick = () => selectPlatform(data.id);
    view.tab.onkeydown = event => {
      const ids = [...views.keys()], index = ids.indexOf(data.id);
      const next = { ArrowRight: (index + 1) % ids.length, ArrowLeft: (index + ids.length - 1) % ids.length, Home: 0, End: ids.length - 1 }[event.key];
      if (next !== undefined) { event.preventDefault(); selectPlatform(ids[next], true); }
    };
    section.id = `account-panel-${data.id}`; section.hidden = true;
    section.setAttribute('role', 'tabpanel'); section.setAttribute('aria-labelledby', view.tab.id);
    section.tabIndex = 0; tabs.append(view.tab);
    view.identity = element('p', data.profile ? `已连接：${data.profile.name}` : '尚未连接', 'text-xs text-slate-500');
    section.append(element('h4', data.label, 'text-sm font-semibold'), view.identity);
    if (data.id === 'qishui') section.append(element('p', '使用抖音 App 扫码，连接该抖音账号对应的汽水音乐曲库。', 'text-xs text-slate-500'));
    if (data.id === 'kugou') section.append(element('p', '使用酷狗音乐标准版 App 扫码；同步歌单，不包含收藏专辑。', 'text-xs text-slate-500'));
    const actions = element('div', '', 'flex flex-wrap items-center gap-2');
    if (data.id === 'qq') {
      view.channel = element('select', '', 'rounded-lg border p-2 text-xs bg-white text-slate-700');
      for (const [value, label] of [['qqmusic', 'QQ 音乐扫码'], ['qq', 'QQ 扫码'], ['wechat', '微信扫码']]) {
        const option = element('option', label); option.value = value; view.channel.append(option);
      }
      view.channel.setAttribute('aria-label', 'QQ 登录方式'); actions.append(view.channel);
    }
    actions.append(button('扫码连接', () => startQr(view)), button('读取目录', () => readCatalog(view)), button('刷新已同步', () => refresh(view)), button('退出账号', async () => {
      await cancelQr(view); await api(`${view.id}/logout`, {});
      view.profile = null; view.identity.textContent = '尚未连接'; catalog(view, []);
      message('已退出平台账号，已保存的歌单仍可使用');
    }));
    view.qr = element('div', '', 'space-y-2'); view.directory = element('div', '', 'max-h-64 overflow-y-auto');
    const selection = element('div', '', 'flex flex-wrap gap-2');
    selection.append(button('全选', async () => { view.directory.querySelectorAll('input').forEach(i => { i.checked = true; }); }),
      button('清空选择', async () => { view.directory.querySelectorAll('input').forEach(i => { i.checked = false; }); }),
      button('同步所选歌单', () => sync(view, [...view.directory.querySelectorAll('input:checked')].map(i => i.value))));
    section.append(actions, view.qr, view.directory, selection); body.append(section); views.set(data.id, view);
    catalog(view, data.catalog || []);
  }
  async function initialize() {
    if (initializing) return;
    initializing = true;
    try {
      csrf = (await api('session', {})).csrf;
      const state = await api('state');
      const tabs = element('div', '', 'account-platform-tabs');
      tabs.setAttribute('role', 'tablist'); tabs.setAttribute('aria-label', '音乐平台'); tabs.setAttribute('aria-orientation', 'horizontal');
      body.replaceChildren(tabs); views.clear(); state.platforms.forEach(data => createPlatform(data, tabs));
      selectPlatform(views.has(activePlatform) ? activePlatform : (state.platforms.find(p => p.profile) || state.platforms[0])?.id);
      initialized = true;
      message('连接后自动读取目录；平台镜像只读，刷新将跟随平台增删和改名。退出账号保留已同步歌单。');
      await showJob(state.job);
    } catch (error) { message(error.message, true); }
    finally { initializing = false; }
  }
  panel.addEventListener('toggle', async () => {
    if (panel.open) {
      if (!initialized) await initialize();
      else { try { await showJob((await api('job')).job); } catch (error) { message(error.message, true); } }
    } else {
      for (const view of views.values()) { try { await cancelQr(view); } catch (_) { /* 二维码仍会到期清理 */ } }
    }
  });
  new MutationObserver(() => {
    if (myPlaylistsModal.classList.contains('hidden')) for (const view of views.values()) void cancelQr(view).catch(() => {});
  }).observe(myPlaylistsModal, { attributes: true, attributeFilter: ['class'] });
})();
