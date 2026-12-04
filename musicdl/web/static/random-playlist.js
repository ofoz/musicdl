/* 封面抽卡：独立的两类歌单池，揭晓后复用现有播放队列。 */
(() => {
  function playablePlaylists(list) {
    return (Array.isArray(list) ? list : []).filter(playlist => playlist &&
      (!playlist.status || playlist.status === 'ready') && Array.isArray(playlist.tracks) &&
      playlist.tracks.some(track => track && track.song_name));
  }

  function randomIndex(length, crypto = globalThis.crypto) {
    if (!Number.isSafeInteger(length) || length <= 0) throw new Error('没有可抽取的歌单');
    const range = 0x100000000;
    const ceiling = range - range % length;
    const value = new Uint32Array(1);
    do { crypto.getRandomValues(value); } while (value[0] >= ceiling);
    return value[0] % length;
  }

  function resolveSource(selected, list) {
    return selected === 'platform' || !playablePlaylists(list).length ? 'platform' : 'mine';
  }

  function displayDeck(pool, winner, limit, pick = randomIndex) {
    // 先从完整歌单池抽签，再取展示样本；歌单很多时也不会偏向前几张。
    const others = pool.filter(item => item !== winner);
    for (let i = others.length - 1; i > 0; i--) {
      const j = pick(i + 1);
      [others[i], others[j]] = [others[j], others[i]];
    }
    const deck = others.slice(0, limit - 1);
    deck.splice(pick(deck.length + 1), 0, winner);
    return deck;
  }

  if (typeof module !== 'undefined' && module.exports) {
    module.exports = { playablePlaylists, randomIndex, resolveSource, displayDeck };
  }
  if (typeof document === 'undefined') return;

  const byId = id => document.getElementById(id);
  const dialog = byId('randomPlaylistDialog');
  const trigger = byId('randomPlaylistBtn');
  const sources = byId('playlistDrawSources');
  const stage = byId('playlistDrawStage');
  const cards = byId('playlistDrawCards');
  const title = byId('playlistDrawTitle');
  const hint = byId('playlistDrawHint');
  const status = byId('playlistDrawStatus');
  const start = byId('playlistDrawStart');
  const back = byId('playlistDrawBack');
  const retry = byId('playlistDrawRetry');
  const play = byId('playlistDrawPlay');
  const sound = byId('playlistDrawSound');
  let selection = 'mine';
  let run = null;
  let result = null;
  let context = null;
  let master = null;
  let muted = false;
  let committing = false;
  const voices = new Set();
  try { muted = localStorage.getItem('soundflow_draw_muted') === '1'; } catch (_) {}

  function updateSound() {
    sound.textContent = muted ? '音效：关' : '音效：开';
    sound.setAttribute('aria-pressed', String(!muted));
    if (master && context) master.gain.setValueAtTime(muted ? 0 : .65, context.currentTime);
  }

  async function unlockSound() {
    // 恢复是异步的，必须等到音频通道就绪后再发声，避免首次点击丢音。
    try {
      const AudioContext = window.AudioContext || window.webkitAudioContext;
      if (!AudioContext) return false;
      if (!context || context.state === 'closed') {
        context = new AudioContext();
        master = context.createGain();
        master.connect(context.destination);
      }
      updateSound();
      if (context.state !== 'running') {
        let timer;
        try {
          await Promise.race([
            context.resume(),
            new Promise((_, reject) => { timer = setTimeout(() => reject(new Error('音频启用超时')), 1200); }),
          ]);
        } finally { clearTimeout(timer); }
      }
      return context.state === 'running';
    } catch (_) { return false; }
  }

  function tone(frequency, duration = .1, delay = 0, type = 'triangle') {
    if (muted || !context || context.state !== 'running') return;
    const now = context.currentTime + delay + .015;
    const oscillator = context.createOscillator();
    const gain = context.createGain();
    oscillator.type = type;
    oscillator.frequency.setValueAtTime(frequency, now);
    oscillator.frequency.exponentialRampToValueAtTime(frequency * .65, now + duration);
    gain.gain.setValueAtTime(.001, now);
    // 保留短暂的主体音量，再平滑收尾；指数衰减到千分之一会让整段音效过轻。
    gain.gain.linearRampToValueAtTime(.45, now + .008);
    gain.gain.linearRampToValueAtTime(.3, now + duration * .45);
    gain.gain.exponentialRampToValueAtTime(.001, now + duration);
    oscillator.connect(gain);
    gain.connect(master);
    oscillator.start(now);
    oscillator.stop(now + duration + .02);
    voices.add(oscillator);
    oscillator.onended = () => { voices.delete(oscillator); oscillator.disconnect(); gain.disconnect(); };
  }

  function chime() {
    [523.25, 659.25, 783.99, 1046.5].forEach((note, i) => tone(note, .5, i * .12, 'sine'));
  }

  function stopRun() {
    run?.abort();
    run = null;
    result = null;
    cards.getAnimations({ subtree: true }).forEach(animation => animation.cancel());
    voices.forEach(voice => { try { voice.stop(); } catch (_) {} });
    voices.clear();
    if (master && context) master.gain.setValueAtTime(0, context.currentTime);
  }

  function pause(ms, signal) {
    return new Promise((resolve, reject) => {
      if (signal.aborted) { reject(new DOMException('已取消', 'AbortError')); return; }
      const abort = () => { clearTimeout(timer); reject(new DOMException('已取消', 'AbortError')); };
      const timer = setTimeout(() => { signal.removeEventListener('abort', abort); resolve(); }, ms);
      signal.addEventListener('abort', abort, { once: true });
    });
  }

  async function json(url, signal) {
    const response = await fetch(url, { signal });
    const data = await response.json();
    if (!response.ok || data.error) throw new Error(data.error || '歌单加载失败，请重试');
    return data;
  }

  function selectSource(source) {
    selection = source;
    sources.querySelectorAll('[data-draw-source]').forEach(button => {
      const active = button.dataset.drawSource === source;
      button.setAttribute('aria-pressed', String(active));
      button.querySelector('small').textContent = active ? '已选中 ✓' : '选择这个来源 →';
    });
    status.textContent = source === 'mine'
      ? '默认抽取我的歌单；没有可播放的歌单时，自动使用网络歌单'
      : '只抽取网络公开精选歌单，不混入我的歌单';
  }

  function showSources() {
    stopRun();
    sources.hidden = false;
    stage.hidden = true;
    start.hidden = false;
    back.hidden = retry.hidden = play.hidden = true;
    title.textContent = '这一次，想去哪里？';
    hint.textContent = '从熟悉的收藏出发，或让新鲜旋律带路。';
    selectSource(selection);
  }

  function makeCard(playlist, index) {
    const card = document.createElement('div');
    card.className = 'playlist-draw__card';
    card.style.setProperty('--card-hue', String((index * 39 + 140) % 360));
    const art = document.createElement('div');
    art.className = 'playlist-draw__art';
    const fallback = document.createElement('span');
    fallback.textContent = '♫';
    fallback.setAttribute('aria-hidden', 'true');
    art.append(fallback);
    const cover = playlist.cover_url || playlist.tracks?.find(track => track?.cover_url)?.cover_url;
    if (cover && /^(https?:\/\/|\/api\/cover\/)/i.test(cover)) {
      const img = document.createElement('img');
      img.alt = '';
      img.referrerPolicy = 'no-referrer';
      img.src = cover;
      img.onerror = () => img.remove();
      art.append(img);
    }
    const name = document.createElement('p');
    name.textContent = playlist.name || '未命名歌单';
    card.append(art, name);
    card.title = name.textContent;
    return card;
  }

  async function commit(signal) {
    if (!result || signal.aborted || committing) return;
    committing = true;
    play.hidden = true;
    try {
      const { playlist, source, tracks } = result;
      // 本地歌单可能在别的标签页被删除，播放前重新检查。
      const current = source === 'mine'
        ? playablePlaylists(getMyPlaylists()).find(item => item.id === playlist.id) : null;
      const queue = source === 'mine' ? current?.tracks : tracks;
      if (!queue?.length) throw new Error('这张歌单已被移除或没有可播放曲目，请重新抽取');
      const valid = queue.filter(track => track && track.song_name);
      if (!valid.length) throw new Error('这张歌单没有可播放曲目，请重新抽取');
      // 关闭抽卡层后再打开现有播放器，保持整张歌单原来的曲目顺序。
      dialog.close();
      showToast(`抽中了《${playlist.name || '未命名歌单'}》，准备播放 ${valid.length} 首`);
      await loadAndPlayPlaylist(valid, 0);
    } catch (error) {
      if (dialog.open) {
        status.textContent = error.message;
        retry.hidden = back.hidden = false;
      } else showToast('歌单播放失败，请在播放器中重试');
    } finally { committing = false; }
  }

  async function draw() {
    stopRun();
    const audioReady = unlockSound();
    run = new AbortController();
    const { signal } = run;
    sources.hidden = true;
    start.hidden = retry.hidden = play.hidden = true;
    back.hidden = false;
    stage.hidden = false;
    cards.classList.remove('is-revealed');
    cards.replaceChildren();
    title.textContent = '把下一首，交给一点运气';
    status.textContent = '正在准备歌单封面…';
    hint.textContent = '正在整理歌单池';
    try {
      const ready = await audioReady;
      if (signal.aborted) return;
      if (ready) tone(440, .16);
      else if (!muted) showToast('音效尚未启用，可关闭再开启音效开关重试');
      const mine = playablePlaylists(getMyPlaylists());
      const source = resolveSource(selection, mine);
      const fallback = source !== selection;
      let pool = mine;
      if (source === 'platform') {
        if (fallback) status.textContent = '我的歌单暂无可播放曲目，已自动转到网络歌单…';
        const catalog = await json('/api/discover/playlists', signal);
        pool = catalog.playlists;
        hint.textContent = `${fallback ? '我的歌单为空，已自动切换 · ' : ''}网易云音乐 · ${pool?.length || 0} 张公开精选${catalog.stale ? ' · 最近缓存' : ''}`;
      } else hint.textContent = `我的歌单 · ${pool.length} 张 · 每张歌单等概率抽取`;
      if (!pool?.length) throw new Error('暂时没有可抽取的歌单，请稍后重试');
      const winner = pool[randomIndex(pool.length)];
      // 少量歌单保持真实数量，不复制卡片伪造随机池。
      const deck = displayDeck(pool, winner, window.innerWidth < 540 ? 12 : 18);
      const reduced = window.matchMedia('(prefers-reduced-motion: reduce)').matches;
      const elements = deck.map(makeCard);
      cards.append(...elements);
      if (!reduced) elements.forEach((card, index) => card.animate([
        { opacity: 0, transform: `translate(${(index % 3 - 1) * 90}px, 90px) rotate(${index % 2 ? 20 : -20}deg) scale(.5)` },
        { opacity: 1, transform: 'translate(0, 0) rotate(0) scale(1)' },
      ], { duration: 550, delay: index * 25, easing: 'cubic-bezier(.2,.8,.2,1)' }));
      status.textContent = '封面已就位，正在洗牌…';
      const winnerIndex = deck.indexOf(winner);
      await pause(reduced ? 100 : 850, signal);
      let lit = -1;
      const steps = reduced ? 1 : 20;
      for (let step = 0; step < steps; step++) {
        if (!reduced && (step === 0 || step === 9)) {
          const center = cards.getBoundingClientRect();
          elements.forEach((card, index) => {
            const rect = card.getBoundingClientRect();
            const x = center.x + center.width / 2 - rect.x - rect.width / 2;
            const y = center.y + center.height / 2 - rect.y - rect.height / 2;
            card.animate([
              { transform: 'translate(0, 0) rotate(0) scale(1)' },
              { transform: `translate(${x}px, ${y}px) rotate(${index % 2 ? 12 : -12}deg) scale(.7)`, offset: .45 },
              { transform: 'translate(0, 0) rotate(0) scale(1)' },
            ], { duration: 600, delay: index * 6, easing: 'ease-in-out' });
          });
        }
        if (lit >= 0) elements[lit].classList.remove('is-lit');
        lit = step === steps - 1 ? winnerIndex : (lit + 1 + randomIndex(Math.max(1, deck.length - 1))) % deck.length;
        elements[lit].classList.add('is-lit');
        tone(550 + step * 19, .1);
        await pause(reduced ? 100 : 65 + Math.pow(step / steps, 3) * 240, signal);
      }
      const chosen = elements[winnerIndex];
      chosen.classList.remove('is-lit');
      const position = chosen.getBoundingClientRect();
      const bounds = cards.getBoundingClientRect();
      chosen.style.setProperty('--winner-x', `${bounds.x + bounds.width / 2 - position.x - position.width / 2}px`);
      chosen.style.setProperty('--winner-y', `${bounds.y + bounds.height / 2 - position.y - position.height / 2}px`);
      chosen.style.setProperty('--winner-scale', String(Math.min(2.1, 190 / position.width)));
      chosen.classList.add('is-winner');
      cards.classList.add('is-revealed');
      if (!reduced) chosen.querySelector('.playlist-draw__art').animate([
        { transform: 'perspective(500px) rotateY(-100deg)', opacity: .4 },
        { transform: 'perspective(500px) rotateY(0)', opacity: 1 },
      ], { duration: 650, easing: 'ease-out' });
      title.textContent = '就是这张，为你揭晓';
      status.textContent = `抽中了《${winner.name || '未命名歌单'}》`;
      chime();
      let tracks = winner.tracks;
      if (source === 'platform') {
        status.textContent += ' · 正在载入曲目…';
        const detail = await json('/api/discover/playlists/' + encodeURIComponent(winner.id), signal);
        tracks = detail.tracks;
        if (!tracks?.length) throw new Error('这张歌单暂时没有可播放的曲目');
        hint.textContent = `网易云音乐 · 已载入 ${tracks.length} 首${detail.total > tracks.length ? ` / 共 ${detail.total} 首` : ''}`;
      }
      if (signal.aborted) return;
      result = { playlist: winner, source, tracks };
      status.textContent = `《${winner.name || '未命名歌单'}》 · 即将自动播放`;
      play.hidden = false;
      await pause(reduced ? 500 : 1600, signal);
      await commit(signal);
    } catch (error) {
      if (signal.aborted || error.name === 'AbortError') return;
      status.textContent = error.message || '抽取失败，请重试';
      title.textContent = '音乐稍等一下';
      back.hidden = retry.hidden = false;
    }
  }

  trigger.addEventListener('click', () => {
    selection = 'mine';
    showSources();
    updateSound();
    dialog.showModal();
    void unlockSound();
    start.focus();
  });
  sources.querySelectorAll('[data-draw-source]').forEach(button => {
    button.addEventListener('click', () => selectSource(button.dataset.drawSource));
  });
  sound.addEventListener('click', async () => {
    muted = !muted;
    updateSound();
    try { localStorage.setItem('soundflow_draw_muted', muted ? '1' : '0'); } catch (_) {}
    if (!muted && await unlockSound() && dialog.open) chime();
  });
  start.addEventListener('click', draw);
  retry.addEventListener('click', draw);
  back.addEventListener('click', showSources);
  play.addEventListener('click', () => run && commit(run.signal));
  byId('playlistDrawClose').addEventListener('click', () => dialog.close());
  dialog.addEventListener('close', () => { stopRun(); trigger.focus(); });
  dialog.addEventListener('cancel', stopRun);
  window.addEventListener('pagehide', () => { stopRun(); if (dialog.open) dialog.close(); });
})();
