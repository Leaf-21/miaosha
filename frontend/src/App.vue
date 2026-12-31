<script setup lang="ts">
import { computed } from 'vue'
import { RouterView, useRoute } from 'vue-router'
import AppHeader from '@/components/AppHeader.vue'
import ToastHost from '@/components/ToastHost.vue'

const route = useRoute()
// 登录页不显示顶部导航（沉浸式入场牌）
const showHeader = computed(() => route.meta.chrome !== 'auth')
const activeNav = computed(() => (route.meta.nav as string) || 'index')
</script>

<template>
  <AppHeader v-if="showHeader" :active="activeNav" />
  <RouterView />
  <ToastHost />
</template>
