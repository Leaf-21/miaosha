/**
 * 公共工具：顶部导航、Toast、倒计时格式化、价格格式化、空状态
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
    el.style.transition = 'opacity .2s';
    el.style.opacity = '0';
    setTimeout(() => el.remove(), 220);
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

/** "¥899.00" 形式：原价、划线价、省额 */
function formatPrice(v) {
  if (v === null || v === undefined) return '-';
  return '¥' + Number(v).toFixed(2);
}

/** 拍品价（数字部分，千分位、最多两位小数，配合 Bebas Neue 展示） */
function priceNum(v) {
  if (v === null || v === undefined) return '-';
  return Number(v).toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

/** 活动状态：stamp 为状态章样式（进行中 / 即将开始 / 已结束） */
function statusInfo(status) {
  if (status === 1) return { text: '进行中', stamp: 'stamp-live' };
  if (status === 0) return { text: '即将开始', stamp: 'stamp-upcoming' };
  return { text: '已结束', stamp: 'stamp-ended' };
}

const EMPTY_ICONS = {
  clock: '<svg viewBox="0 0 24 24"><circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/></svg>',
  receipt: '<svg viewBox="0 0 24 24"><path d="M6 3h12v18l-2-1.5L14 21l-2-1.5L10 21l-2-1.5L6 21V3z"/><path d="M9 8h6M9 12h6"/></svg>',
  bag: '<svg viewBox="0 0 24 24"><path d="M5 8h14l1 12H4L5 8z"/><path d="M9 8V6a3 3 0 0 1 6 0v2"/></svg>',
  lock: '<svg viewBox="0 0 24 24"><rect x="5" y="11" width="14" height="9" rx="2"/><path d="M8 11V8a4 4 0 0 1 8 0v3"/></svg>'
};

function emptyHtml(icon, title, desc, actionHtml) {
  return `<div class="empty">${EMPTY_ICONS[icon] || ''}
    <div class="empty-title">${escapeHtml(title)}</div>
    ${desc ? `<div class="empty-desc">${escapeHtml(desc)}</div>` : ''}
    ${actionHtml || ''}
  </div>`;
}

/** 渲染顶部导航；active: index | order | admin */
function renderHeader(active) {
  const user = API.getUser();
  const isAdmin = user && user.role === 1;

  const nav = [];
  nav.push(`<a href="/index.html" class="${active === 'index' ? 'active' : ''}">秒杀场次</a>`);
  if (user) {
    nav.push(`<a href="/order.html" class="${active === 'order' ? 'active' : ''}">我的订单</a>`);
  }
  if (isAdmin) {
    nav.push(`<a href="/admin.html" class="${active === 'admin' ? 'active' : ''}">管理后台</a>`);
  }
  const right = user
    ? `<span class="user">你好，<b>${escapeHtml(user.nickname || user.username)}</b></span>
       <button class="btn btn-ghost btn-sm" onclick="API.logout()">退出登录</button>`
    : `<a class="btn btn-primary btn-sm" href="/login.html">登录 / 注册</a>`;

  const header = document.createElement('header');
  header.className = 'app-header';
  header.innerHTML = `
    <div class="inner">
      <a class="brand" href="/index.html">
        <span class="brand-mark">秒</span>
        <span class="brand-name">秒杀系统</span>
      </a>
      <nav class="nav">${nav.join('')}</nav>
      <div class="header-right">${right}</div>
    </div>`;
  document.body.prepend(header);
}
