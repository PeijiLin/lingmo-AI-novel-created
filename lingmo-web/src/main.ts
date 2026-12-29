import '@fontsource/noto-serif-sc/400.css'
import '@fontsource/noto-serif-sc/600.css'
import 'lxgw-wenkai-webfont/lxgwwenkai-regular.css'
import './assets/main.css'

import { createApp } from 'vue'
import { createPinia } from 'pinia'
import piniaPluginPersistedstate from 'pinia-plugin-persistedstate'

import App from './App.vue'
import { initAppTheme } from './composables/useAppTheme'
import router from './router'

// HTTP 单实例（utils/http.ts）在模块加载即生效，无需副作用导入

initAppTheme()

const pinia = createPinia()
pinia.use(piniaPluginPersistedstate)
const app = createApp(App)
app.use(pinia)
app.use(router)
app.mount('#app')
