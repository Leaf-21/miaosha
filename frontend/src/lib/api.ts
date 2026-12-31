import type { UserVO } from './types'

export interface ApiResult<T = unknown> {
  code: number
  message: string
  data: T
}

const TOKEN_KEY = 'miaosha_token'
const USER_KEY = 'miaosha_user'

function readUser(): UserVO | null {
  try {
    return JSON.parse(localStorage.getItem(USER_KEY) || 'null')
  } catch {
    return null
  }
}

/**
 * 后端 API 封装：统一携带 token、处理业务错误码与 401 跳转登录
 * 后端统一返回 { code, message, data }，code === 0 表示成功
 */
export const api = {
  getToken(): string {
    return localStorage.getItem(TOKEN_KEY) || ''
  },

  getUser(): UserVO | null {
    return readUser()
  },

  saveSession(token: string, user: UserVO): void {
    localStorage.setItem(TOKEN_KEY, token)
    localStorage.setItem(USER_KEY, JSON.stringify(user))
  },

  clearSession(): void {
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
  },

  async request<T>(method: string, url: string, body?: unknown): Promise<ApiResult<T>> {
    const headers: Record<string, string> = { 'Content-Type': 'application/json' }
    const token = this.getToken()
    if (token) headers['Authorization'] = 'Bearer ' + token
    let resp: Response
    try {
      resp = await fetch(url, {
        method,
        headers,
        body: body === undefined ? undefined : JSON.stringify(body)
      })
    } catch {
      return { code: -1, message: '网络异常，请确认后端服务已启动', data: null as T }
    }
    let data: ApiResult<T>
    try {
      data = await resp.json()
    } catch {
      return { code: -1, message: '服务响应异常', data: null as T }
    }
    if (data.code === 401) {
      this.clearSession()
      if (location.pathname !== '/login') {
        const redirect = encodeURIComponent(location.pathname + location.search)
        setTimeout(() => {
          location.href = '/login?redirect=' + redirect
        }, 400)
      }
    }
    return data
  },

  get<T>(url: string): Promise<ApiResult<T>> {
    return this.request<T>('GET', url)
  },

  post<T>(url: string, body?: unknown): Promise<ApiResult<T>> {
    return this.request<T>('POST', url, body)
  },

  put<T>(url: string, body?: unknown): Promise<ApiResult<T>> {
    return this.request<T>('PUT', url, body)
  }
}
