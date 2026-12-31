/**
 * 公共工具：顶部导航、Toast、倒计时格式化、HTML 转义
 */
function escapeHtml(str) {
  if (str === null || str === undefined) return '';
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function toast(message, type) {
  let wrap = document.querySelector('.toast-wrap');
  if (!wrap) {
    wrap = document.createElement('div');
    wrap.className = 'toast-wrap';
    document.body.appendChild(wrap);
  }
  const el = document.createElement('div');
  el.className = 'toast' + (type ? ' ' + type : '');
  el.textContent = message;
  wrap.appendChild(el);
  setTimeout(() => {
    el.style.transition = 'opacity .25s, transform .25s';
    el.style.opacity = '0';
    el.style.transform = 'translateY(-6px)';
    setTimeout(() => el.remove(), 260);
  }, 2400);
}

/** 秒 -> "HH:MM:SS" 或 "X天 HH:MM:SS" */
function formatCountdown(totalSeconds) {
  let s = Math.max(0, Math.floor(totalSeconds));
  const days = Math.floor(s / 86400);
  s %= 86400;
  const h = Math.floor(s / 3600);
  const m = Math.floor((s % 3600) / 60);
  const sec = s % 60;
  const pad = (n) => String(n).padStart(2, '0');
  const hms = pad(h) + ':' + pad(m) + ':' + pad(sec);
  return days > 0 ? days + '天 ' + hms : hms;
}

function formatPrice(v) {
  if (v === null || v === undefined) return '-';
  return '¥' + Number(v).toFixed(2);
}

function statusInfo(status) {
  if (status === 1) return { text: '进行中', cls: 'ongoing', badge: 'badge-ongoing' };
  if (status === 0) return { text: '即将开始', cls: 'upcoming', badge: 'badge-upcoming' };
  return { text: '已结束', cls: 'ended', badge: 'badge-ended' };
}

/** 渲染顶部导航；active: index | order | admin */
function renderHeader(active) {
  const user = API.getUser();
  const isAdmin = user && user.role === 1;
  const nav = [];
  nav.push(`<a href="/index.html" class="${active === 'index' ? 'active' : ''}">⚡ 秒杀抢购</a>`);
  if (user) {
    nav.push(`<a href="/order.html" class="${active === 'order' ? 'active' : ''}">我的订单</a>`);
  }
  if (isAdmin) {
    nav.push(`<a href="/admin.html" class="${active === 'admin' ? 'active' : ''}">管理后台</a>`);
  }
  const right = user
    ? `<span class="user">Hi，<b>${escapeHtml(user.nickname || user.username)}</b></span>
       <button class="btn btn-outline btn-sm" onclick="API.logout()">退出登录</button>`
    : `<a class="btn btn-primary btn-sm" href="/login.html">登录 / 注册</a>`;

  const header = document.createElement('header');
  header.className = 'app-header';
  header.innerHTML = `
    <div class="inner">
      <a class="brand" href="/index.html"><span class="bolt">⚡</span><span><span class="accent">秒杀</span>系统</span></a>
      <nav class="nav">${nav.join('')}</nav>
      <div class="header-right">${right}</div>
    </div>`;
  document.body.prepend(header);
}
