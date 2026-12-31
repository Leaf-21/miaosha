import { defineStore } from 'pinia'

export interface ToastItem {
  id: number
  message: string
  type: '' | 'success' | 'error'
}

let seq = 0

export const useToastStore = defineStore('toast', {
  state: () => ({
    items: [] as ToastItem[]
  }),
  actions: {
    push(message: string, type: '' | 'success' | 'error' = '') {
      const id = ++seq
      this.items.push({ id, message, type })
      window.setTimeout(() => {
        this.items = this.items.filter((t) => t.id !== id)
      }, 2600)
    },
    success(message: string) {
      this.push(message, 'success')
    },
    error(message: string) {
      this.push(message, 'error')
    }
  }
})
