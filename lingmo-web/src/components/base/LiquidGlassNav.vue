<script setup lang="ts">
/**
 * 液态玻璃悬浮胶囊导航：
 * 外层为暖雾磨砂胶囊（.liquid-glass-pill），内层为可平滑滑动的激活胶囊（.liquid-glass-active）。
 * 首帧或 jsdom（offsetWidth === 0）下自动在激活项上直接渲染回退胶囊样式，避免激活态缺失。
 */
import {
  computed,
  onBeforeUnmount,
  onMounted,
  ref,
  watch,
  type Component,
  type ComponentPublicInstance,
} from 'vue'
import { RouterLink } from 'vue-router'
import { isMotionReduced } from '@/composables/useScrollReveal'
import { cn } from '@/utils/cn'

export interface LiquidGlassNavItem {
  key: string
  label: string
  to?: string
  href?: string
  icon: Component
  active?: boolean
}

const props = withDefaults(
  defineProps<{
    items: ReadonlyArray<LiquidGlassNavItem>
    ariaLabel?: string
    class?: string
  }>(),
  {
    ariaLabel: '主导航',
  },
)

const emit = defineEmits<{
  select: [key: string]
}>()

const navRef = ref<HTMLElement | null>(null)
const itemEls = new Map<string, HTMLElement>()
const indicator = ref({ left: 0, width: 0, ready: false })
const motionReduced = ref(false)

let observer: ResizeObserver | null = null
let observedNav: HTMLElement | null = null
let observedActive: HTMLElement | null = null

const activeKey = computed(() => props.items.find((item) => item.active)?.key ?? null)
const itemsSignature = computed(() =>
  props.items
    .map((item) => `${item.key}:${item.active ? 1 : 0}:${item.label}:${item.to ?? ''}:${item.href ?? ''}`)
    .join('|'),
)
const indicatorReady = computed(() => indicator.value.ready && indicator.value.width > 0)

const indicatorStyle = computed(() => {
  if (!indicatorReady.value) return undefined
  return {
    transform: `translateX(${indicator.value.left}px)`,
    width: `${indicator.value.width}px`,
  }
})

const indicatorClass = computed(() =>
  cn(
    'liquid-glass-active pointer-events-none absolute top-1 bottom-1 left-0 z-0 rounded-full',
    motionReduced.value
      ? 'transition-none'
      : 'transition-[transform,width] duration-300 ease-[var(--ease-ink)]',
  ),
)

function resolveElement(target: Element | ComponentPublicInstance | null): HTMLElement | null {
  if (!target) return null
  if (target instanceof HTMLElement) return target
  if ('$el' in target && target.$el instanceof HTMLElement) return target.$el
  return null
}

function setItemRef(key: string, target: Element | ComponentPublicInstance | null) {
  const el = resolveElement(target)
  if (el) itemEls.set(key, el)
  else itemEls.delete(key)
}

function itemClass(item: LiquidGlassNavItem): string {
  return cn(
    'relative z-10 inline-flex items-center gap-1.5 whitespace-nowrap rounded-full px-3.5 py-1.5 text-body-sm transition-colors duration-150 focus-visible:outline-solid focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ink-indigo/60',
    item.active
      ? cn('font-semibold text-ink', !indicatorReady.value && 'liquid-glass-active')
      : 'font-medium text-ink-secondary hover:text-ink',
  )
}

function updateIndicator(left: number, width: number, ready: boolean) {
  const current = indicator.value
  if (current.left === left && current.width === width && current.ready === ready) return
  indicator.value = { left, width, ready }
}

function syncObserver(activeEl: HTMLElement | null) {
  if (typeof ResizeObserver === 'undefined') return
  if (!observer) {
    observer = new ResizeObserver(() => {
      measure()
    })
  }
  const navEl = navRef.value
  if (observedNav !== navEl) {
    if (observedNav) observer.unobserve(observedNav)
    observedNav = navEl
    if (observedNav) observer.observe(observedNav)
  }
  if (observedActive !== activeEl) {
    if (observedActive) observer.unobserve(observedActive)
    observedActive = activeEl
    if (observedActive) observer.observe(observedActive)
  }
}

function measure() {
  motionReduced.value = isMotionReduced()
  const activeEl = activeKey.value ? (itemEls.get(activeKey.value) ?? null) : null
  syncObserver(activeEl)
  if (!activeEl || activeEl.offsetWidth <= 0) {
    updateIndicator(0, 0, false)
    return
  }
  updateIndicator(activeEl.offsetLeft, activeEl.offsetWidth, true)
}

function disconnectObserver() {
  observer?.disconnect()
  observer = null
  observedNav = null
  observedActive = null
}

onMounted(() => {
  measure()
})

watch([activeKey, itemsSignature], () => {
  measure()
}, { flush: 'post' })

onBeforeUnmount(() => {
  disconnectObserver()
  itemEls.clear()
})
</script>

<template>
  <nav
    ref="navRef"
    :aria-label="props.ariaLabel"
    data-liquid-glass-nav
    :class="cn('liquid-glass-pill relative inline-flex items-center gap-0.5 rounded-full p-1', props.class)"
  >
    <span
      v-show="indicatorReady"
      data-liquid-indicator
      aria-hidden="true"
      :class="indicatorClass"
      :style="indicatorStyle"
    />
    <template v-for="item in props.items" :key="item.key">
      <RouterLink
        v-if="item.to"
        :ref="(el) => setItemRef(item.key, el)"
        :to="item.to"
        :aria-current="item.active ? 'page' : undefined"
        :data-active="item.active ? 'true' : undefined"
        :class="itemClass(item)"
        @click="emit('select', item.key)"
      >
        <component
          :is="item.icon"
          class="size-4 shrink-0 text-cinnabar"
          :stroke-width="1.85"
          aria-hidden="true"
        />
        <span>{{ item.label }}</span>
      </RouterLink>
      <a
        v-else-if="item.href"
        :ref="(el) => setItemRef(item.key, el)"
        :href="item.href"
        :aria-current="item.active ? 'page' : undefined"
        :data-active="item.active ? 'true' : undefined"
        :class="itemClass(item)"
        @click="emit('select', item.key)"
      >
        <component
          :is="item.icon"
          class="size-4 shrink-0 text-cinnabar"
          :stroke-width="1.85"
          aria-hidden="true"
        />
        <span>{{ item.label }}</span>
      </a>
      <button
        v-else
        :ref="(el) => setItemRef(item.key, el)"
        type="button"
        :aria-current="item.active ? 'page' : undefined"
        :data-active="item.active ? 'true' : undefined"
        :class="itemClass(item)"
        @click="emit('select', item.key)"
      >
        <component
          :is="item.icon"
          class="size-4 shrink-0 text-cinnabar"
          :stroke-width="1.85"
          aria-hidden="true"
        />
        <span>{{ item.label }}</span>
      </button>
    </template>
  </nav>
</template>
