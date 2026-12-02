// 自動視聴用の WebView だけに、すべてのフレームへ読み込み開始時から注入される。
// アプリとは window.wmAuto（WebMessageListener）でやり取りする。
(function () {
  if (window.__wmAuto) return;
  window.__wmAuto = 1;

  // 小窓（フォーカスなし）でも「表示中・操作中」として扱わせる
  try {
    var dp = Document.prototype;
    Object.defineProperty(dp, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(dp, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(dp, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(dp, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
    dp.hasFocus = function () { return true; };
  } catch (e) {}
  function block(e) { e.stopImmediatePropagation(); }
  document.addEventListener('visibilitychange', block, true);
  document.addEventListener('webkitvisibilitychange', block, true);
  window.addEventListener('blur', block, true);

  var bridge = window.wmAuto;
  if (!bridge) return;
  function post(o) { try { bridge.postMessage(JSON.stringify(o)); } catch (e) {} }

  function visible(el) {
    if (!el) return false;
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0;
  }
  function mainVideo() {
    var best = null, area = -1;
    var list = document.querySelectorAll('video');
    for (var i = 0; i < list.length; i++) {
      var r = list[i].getBoundingClientRect();
      var a = r.width * r.height;
      if (a > area) { best = list[i]; area = a; }
    }
    return best;
  }
  var PLAY_SEL = [
    '.vjs-big-play-button', '.vjs-play-control.vjs-paused', '.plyr__control--overlaid', '.jw-icon-display',
    '.mejs__overlay-play', '.ytp-large-play-button', '.fp-play', '.bmpui-ui-hugeplaybacktogglebutton',
    'button[aria-label*="再生"]', 'button[title*="再生"]', 'button[aria-label*="Play"]', 'button[aria-label*="play"]',
    '[class*="big-play"]', '[class*="play-button"]', '[class*="playButton"]', '[class*="btn-play"]', '[class*="PlayButton"]'
  ].join(',');
  function clickPlay() {
    var list = document.querySelectorAll(PLAY_SEL);
    for (var i = 0; i < list.length; i++) {
      if (visible(list[i])) { list[i].click(); return true; }
    }
    return false;
  }
  function mute(v) {
    try { v.muted = true; v.volume = 0; } catch (e) {}
  }

  function tryPlay() {
    var v = mainVideo();
    if (!v) { clickPlay(); return; }
    mute(v);
    if (!v.paused && !v.ended) return;
    if (v.readyState === 0 && !v.currentSrc) { clickPlay(); return; }
    try {
      var p = v.play();
      if (p && p.catch) p.catch(function () { clickPlay(); });
    } catch (e) { clickPlay(); }
  }

  // 動画をプレビュー窓いっぱいに表示（親は iframe を、iframe 内は動画を広げる）
  function fill() {
    if (document.getElementById('wm-auto-fs')) return;
    var target = mainVideo();
    if (!target) {
      var frames = document.querySelectorAll('iframe'), area = 0;
      for (var i = 0; i < frames.length; i++) {
        var r = frames[i].getBoundingClientRect();
        if (r.width * r.height > area) { area = r.width * r.height; target = frames[i]; }
      }
    }
    if (!target) return;
    target.setAttribute('data-wm-auto-fs', '1');
    var s = document.createElement('style');
    s.id = 'wm-auto-fs';
    s.textContent = '[data-wm-auto-fs]{position:fixed!important;inset:0!important;width:100vw!important;' +
      'height:100vh!important;max-width:none!important;max-height:none!important;margin:0!important;' +
      'transform:none!important;z-index:2147483647!important;background:#000!important;object-fit:contain!important}';
    (document.head || document.documentElement).appendChild(s);
  }

  // 再生中はミュートを維持（プレーヤーが解除しても戻す）
  document.addEventListener('volumechange', function (e) {
    var v = e.target;
    if (v && v.tagName === 'VIDEO' && (!v.muted || v.volume > 0)) mute(v);
  }, true);
  document.addEventListener('ended', function (e) {
    var v = e.target;
    if (v && v.tagName === 'VIDEO') post({ type: 'ended', href: location.href });
  }, true);

  // 定期的に進捗を報告
  setInterval(function () {
    var v = mainVideo();
    if (v) {
      post({
        type: 'progress', cur: v.currentTime || 0, dur: isFinite(v.duration) ? v.duration : 0,
        paused: v.paused, ended: v.ended, host: location.hostname
      });
    }
    // LearningX の「学習の進捗状況: 0秒(0%)」
    var body = document.body ? document.body.innerText : '';
    var m = body && body.match(/学習の進捗状況[:：]\s*[^(（]*[(（]\s*(\d+)\s*%/);
    if (m) post({ type: 'lx', pct: parseInt(m[1], 10) });
  }, 4000);

  // Moodle の LTI 画面で「新しいウィンドウで開く」形式なら、同じ画面で起動する
  if (location.pathname.indexOf('/mod/lti/view.php') >= 0) {
    setTimeout(function () {
      if (document.querySelector('iframe#contentframe, iframe[src*="launch.php"]')) return;
      var a = document.querySelector('a[href*="/mod/lti/launch.php"]');
      if (a) location.href = a.href;
    }, 2500);
  }

  bridge.onmessage = function (ev) {
    var m;
    try { m = JSON.parse(ev.data); } catch (e) { return; }
    if (m.cmd === 'play') tryPlay();
    if (m.cmd === 'fill') fill();
  };
  post({ type: 'hello', host: location.hostname });
})();
