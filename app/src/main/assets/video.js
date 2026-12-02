// すべてのフレーム（iframe 内の H5P / 動画プレーヤー含む）にページ読み込み開始時から注入される。
// アプリとは window.wmVideo（WebMessageListener）でやり取りする。
(function () {
  if (window.__wmVideo) return;
  window.__wmVideo = 1;
  var bridge = window.wmVideo;
  if (!bridge) return;

  var rate = 1;
  var reported = {};
  var fsEl = null;
  var fsSavedControls = null;

  function post(o) {
    try { bridge.postMessage(JSON.stringify(o)); } catch (e) {}
  }
  function videos() {
    return Array.prototype.slice.call(document.querySelectorAll('video'));
  }
  function report(v) {
    var src = v.currentSrc || v.src || '';
    var key = src || 'video';
    if (reported[key]) return;
    reported[key] = 1;
    post({ type: 'video', src: src, title: document.title || '' });
  }
  function onMedia(e) {
    var v = e.target;
    if (!v || v.tagName !== 'VIDEO') return;
    report(v);
    if (rate !== 1 && v.playbackRate !== rate) {
      try { v.playbackRate = rate; } catch (x) {}
    }
  }
  // メディアイベントはバブリングしないのでキャプチャで拾う
  document.addEventListener('loadedmetadata', onMedia, true);
  document.addEventListener('play', onMedia, true);
  document.addEventListener('playing', onMedia, true);

  function largestTarget() {
    var list = videos();
    if (!list.length) list = Array.prototype.slice.call(document.querySelectorAll('iframe'));
    var best = null, area = 0;
    list.forEach(function (el) {
      var r = el.getBoundingClientRect();
      var a = r.width * r.height;
      if (r.width > 80 && r.height > 60 && a > area) { best = el; area = a; }
    });
    return best;
  }

  // 疑似全画面: 一番大きい動画（なければ iframe）を画面いっぱいに広げる。
  // 親フレームは iframe を、iframe 内は動画を広げるので、入れ子でも動画が全画面になる。
  function setFullscreen(on) {
    var style = document.getElementById('wm-fs-style');
    if (on) {
      if (fsEl) return;
      fsEl = largestTarget();
      if (!fsEl) return;
      fsEl.setAttribute('data-wm-fs', '1');
      if (fsEl.tagName === 'VIDEO') {
        fsSavedControls = fsEl.controls;
        fsEl.controls = true;
      }
      if (!style) {
        style = document.createElement('style');
        style.id = 'wm-fs-style';
        style.textContent =
          '[data-wm-fs]{position:fixed!important;left:0!important;top:0!important;right:0!important;bottom:0!important;' +
          'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
          'margin:0!important;border:0!important;transform:none!important;z-index:2147483647!important;' +
          'background:#000!important;object-fit:contain!important}' +
          'html,body{overflow:hidden!important}';
        (document.head || document.documentElement).appendChild(style);
      }
    } else {
      if (style) style.parentNode.removeChild(style);
      if (fsEl) {
        fsEl.removeAttribute('data-wm-fs');
        if (fsEl.tagName === 'VIDEO' && fsSavedControls !== null) fsEl.controls = fsSavedControls;
      }
      fsEl = null;
      fsSavedControls = null;
    }
  }

  bridge.onmessage = function (ev) {
    var m;
    try { m = JSON.parse(ev.data); } catch (e) { return; }
    if (typeof m.rate === 'number') {
      rate = m.rate;
      videos().forEach(function (v) { try { v.playbackRate = rate; } catch (e) {} });
    }
    if (typeof m.fs === 'boolean') setFullscreen(m.fs);
  };

  post({ type: 'hello' });
})();
