/**
 * 前端 API 封装：统一携带 token、处理业务错误码与 401 跳转
 * 后端统一返回 { code, message, data }，code === 0 表示成功
 */
const API = {
  tokenKey: 'miaosha_token',
  userKey: 'miaosha_user',

  getToken() {
    return localStorage.getItem(this.tokenKey) || '';
  },

  getUser() {
    try {
      return JSON.parse(localStorage.getItem(this.userKey) || 'null');
    } catch (e) {
      return null;
    }
  },

  saveSession(token, user) {
    localStorage.setItem(this.tokenKey, token);
    localStorage.setItem(this.userKey, JSON.stringify(user));
  },

  clearSession() {
    localStorage.removeItem(this.tokenKey);
    localStorage.removeItem(this.userKey);
  },

  async request(method, url, body) {
    const headers = { 'Content-Type': 'application/json' };
    const token = this.getToken();
    if (token) {
      headers['Authorization'] = 'Bearer ' + token;
    }
    let resp;
    try {
      resp = await fetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body)
      });
    } catch (e) {
      return { code: -1, message: '网络异常，请确认后端服务已启动' };
    }
    let data;
    try {
      data = await resp.json();
    } catch (e) {
      return { code: -1, message: '服务响应异常' };
    }
    if (data.code === 401) {
      this.clearSession();
      if (!location.pathname.endsWith('/login.html')) {
        const redirect = encodeURIComponent(location.pathname + location.search);
        setTimeout(() => { location.href = '/login.html?redirect=' + redirect; }, 500);
      }
    }
    return data;
  },

  get(url) {
    return this.request('GET', url);
  },

  post(url, body) {
    return this.request('POST', url, body);
  },

  put(url, body) {
    return this.request('PUT', url, body);
  },

  async logout() {
    try { await this.post('/api/auth/logout'); } catch (e) { /* ignore */ }
    this.clearSession();
    location.href = '/index.html';
  }
};
