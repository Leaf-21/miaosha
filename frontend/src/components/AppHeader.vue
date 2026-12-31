<script setup lang="ts">
import { RouterLink } from 'vue-router'
import { useAuthStore } from '@/stores/auth'

defineProps<{ active?: string }>()
const auth = useAuthStore()
</script>

<template>
  <header class="app-header">
    <div class="inner">
      <RouterLink class="brand" to="/">
        <span class="brand-mark">秒</span>
        <span class="brand-name">秒杀系统</span>
      </RouterLink>
      <nav class="nav">
        <RouterLink to="/" :class="{ active: active === 'index' }">秒杀场次</RouterLink>
        <RouterLink v-if="auth.loggedIn" to="/order" :class="{ active: active === 'order' }">我的订单</RouterLink>
        <RouterLink v-if="auth.isAdmin" to="/admin" :class="{ active: active === 'admin' }">管理后台</RouterLink>
      </nav>
      <div class="header-right">
        <template v-if="auth.loggedIn">
          <span class="user">你好，<b>{{ auth.user?.nickname || auth.user?.username }}</b></span>
          <button class="btn btn-ghost btn-sm" type="button" @click="auth.logout()">退出登录</button>
        </template>
        <RouterLink v-else class="btn btn-primary btn-sm" to="/login">登录 / 注册</RouterLink>
      </div>
    </div>
  </header>
</template>
