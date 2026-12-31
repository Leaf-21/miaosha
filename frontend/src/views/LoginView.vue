<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { api } from '@/lib/api'
import type { LoginVO } from '@/lib/types'
import { useAuthStore } from '@/stores/auth'
import { useToastStore } from '@/stores/toast'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const toast = useToastStore()

const tab = ref<'login' | 'register'>('login')
const submitting = ref(false)

const loginForm = reactive({ username: '', password: '' })
const regForm = reactive({ username: '', nickname: '', password: '', confirm: '' })

function redirectTarget(): string {
  const r = route.query.redirect
  // 仅允许站内路径，避免开放重定向
  return typeof r === 'string' && r.startsWith('/') && !r.startsWith('//') ? r : '/'
}

async function doLogin() {
  if (submitting.value) return
  submitting.value = true
  const res = await api.post<LoginVO>('/api/auth/login', {
    username: loginForm.username.trim(),
    password: loginForm.password
  })
  submitting.value = false
  if (res.code === 0) {
    auth.saveSession(res.data.token, res.data.user)
    toast.success('登录成功')
    setTimeout(() => router.push(redirectTarget()), 250)
  } else {
    toast.error(res.message || '登录失败')
  }
}

async function doRegister() {
  if (submitting.value) return
  if (regForm.password !== regForm.confirm) {
    toast.error('两次输入的密码不一致')
    return
  }
  submitting.value = true
  const res = await api.post<LoginVO>('/api/auth/register', {
    username: regForm.username.trim(),
    password: regForm.password,
    nickname: regForm.nickname.trim() || undefined
  })
  submitting.value = false
  if (res.code === 0) {
    auth.saveSession(res.data.token, res.data.user)
    toast.success('注册成功，已自动登录')
    setTimeout(() => router.push(redirectTarget()), 250)
  } else {
    toast.error(res.message || '注册失败')
  }
}
</script>

<template>
  <div class="auth-page">
    <div class="auth-card">
      <div class="auth-head">
        <span class="brand-mark">秒</span>
        <span class="name">秒杀系统</span>
      </div>
      <p class="auth-sub">登录后参与限时秒杀，每人限购 1 件。</p>

      <div class="tabs">
        <button id="tabLogin" type="button" :class="{ active: tab === 'login' }" @click="tab = 'login'">登录</button>
        <button id="tabRegister" type="button" :class="{ active: tab === 'register' }" @click="tab = 'register'">注册</button>
      </div>

      <form v-if="tab === 'login'" @submit.prevent="doLogin">
        <div class="form-group">
          <label for="loginUsername">用户名</label>
          <input id="loginUsername" v-model="loginForm.username" placeholder="请输入用户名" autocomplete="username" required>
        </div>
        <div class="form-group">
          <label for="loginPassword">密码</label>
          <input id="loginPassword" v-model="loginForm.password" type="password" placeholder="请输入密码" autocomplete="current-password" required>
        </div>
        <button class="btn btn-primary btn-block btn-lg" type="submit" :disabled="submitting">{{ submitting ? '登录中...' : '登录' }}</button>
      </form>

      <form v-else @submit.prevent="doRegister">
        <div class="form-group">
          <label for="regUsername">用户名</label>
          <input id="regUsername" v-model="regForm.username" placeholder="4-20 位字母、数字或下划线" autocomplete="username" required>
        </div>
        <div class="form-group">
          <label for="regNickname">昵称（选填）</label>
          <input id="regNickname" v-model="regForm.nickname" placeholder="怎么称呼你" maxlength="20">
        </div>
        <div class="form-group">
          <label for="regPassword">密码</label>
          <input id="regPassword" v-model="regForm.password" type="password" placeholder="6-32 位密码" autocomplete="new-password" required>
        </div>
        <div class="form-group">
          <label for="regConfirm">确认密码</label>
          <input id="regConfirm" v-model="regForm.confirm" type="password" placeholder="请再次输入密码" autocomplete="new-password" required>
        </div>
        <button class="btn btn-primary btn-block btn-lg" type="submit" :disabled="submitting">{{ submitting ? '注册中...' : '注册' }}</button>
      </form>

      <div class="auth-demo">
        <div>演示账号 <code>test01</code> / <code>123456</code></div>
        <div>管理员账号 <code>admin</code> / <code>admin123</code></div>
      </div>
    </div>
  </div>
</template>
