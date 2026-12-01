// 早稲田のログイン画面（Moodle / Microsoft / 大学IdP）で ID・パスワードを自動入力する。
// アプリ側が window.__WM_CRED = {u, p} を設定してからこのスクリプトを実行する。
(function () {
  var cred = window.__WM_CRED || {};
  try { delete window.__WM_CRED; } catch (e) { window.__WM_CRED = undefined; }
  if (window.__wmAutoLoginRunning) return;
  window.__wmAutoLoginRunning = true;

  var host = location.hostname;
  var done = {};

  function report(step) {
    try { WaseMoo.onAutoLogin(step); } catch (e) {}
  }
  function visible(el) {
    if (!el || el.disabled) return false;
    var r = el.getBoundingClientRect();
    return r.width > 0 && r.height > 0 && getComputedStyle(el).visibility !== 'hidden';
  }
  function q(sel) {
    var els = document.querySelectorAll(sel);
    for (var i = 0; i < els.length; i++) if (visible(els[i])) return els[i];
    return null;
  }
  function setVal(el, v) {
    var desc = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value');
    el.focus();
    desc.set.call(el, v);
    el.dispatchEvent(new Event('input', { bubbles: true }));
    el.dispatchEvent(new Event('change', { bubbles: true }));
  }
  function later(fn) { setTimeout(fn, 400); }

  var SUBMIT = '#idSIButton9, button[name="_eventId_proceed"], button[type="submit"], input[type="submit"]';
  var ticks = 0;
  var timer = setInterval(function () {
    if (++ticks > 60) { stop(); return; }

    // エラーメッセージ（パスワード違いなど）が出ていたら止める
    var err = q('#passwordError, #usernameError, .loginerrors, #loginerrormessage, .form-error, .output--failure, .alert-danger');
    if (err && err.textContent.trim() && (done.user || done.pass)) { report('error'); stop(); return; }

    // Moodle のログインページ: 「Waseda ID でログイン」等のボタンを押す
    if (host === 'wsdmoodle.waseda.jp') {
      var idp = q('a.login-identityprovider-btn, a[href*="auth/saml2"], a[href*="auth/shibboleth"], a[href*="auth/oauth2"]');
      if (idp && !done.idp) { done.idp = 1; report('idp'); idp.click(); stop(); return; }
    }

    // Microsoft:「サインインの状態を維持しますか?」→ はい（次回からパスワード不要に）
    var kmsi = q('#KmsiCheckboxField');
    if (kmsi || /\/kmsi/i.test(location.pathname)) {
      var yes = q('#idSIButton9');
      if (yes && !done.kmsi) {
        done.kmsi = 1;
        if (kmsi && !kmsi.checked) kmsi.click();
        report('kmsi');
        later(function () { yes.click(); });
      }
      return;
    }

    // Microsoft: アカウント選択画面
    if (cred.u && !done.tile) {
      var tile = q('[data-test-id="' + cred.u.replace(/"/g, '') + '"]');
      if (tile) { done.tile = 1; report('tile'); tile.click(); return; }
    }

    if (!cred.u || !cred.p) return;

    var user = q('input[name="loginfmt"], input[name="j_username"], input#username, input[name="username"], input[type="email"]');
    var pass = q('input[name="passwd"], input[name="j_password"], input#password, input[type="password"]');

    if (pass && !done.pass) {
      if (user && !user.value) setVal(user, cred.u);
      setVal(pass, cred.p);
      done.pass = 1;
      report('pass');
      later(function () {
        var b = q(SUBMIT);
        if (b) b.click(); else if (pass.form) pass.form.submit();
      });
      return;
    }

    if (user && !pass && !done.user) {
      if (!user.value) setVal(user, cred.u);
      done.user = 1;
      report('user');
      later(function () { var b = q(SUBMIT); if (b) b.click(); });
    }
  }, 500);

  function stop() {
    clearInterval(timer);
    window.__wmAutoLoginRunning = false;
  }
})();
