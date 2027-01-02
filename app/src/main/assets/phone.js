// YouTube on the phone, which is the car's remote: a video that is tapped goes to the car (`remote`), nothing plays here,
// and each video of a list has a download button.
(() => {
  if (window !== top || window.__phone) return
  const send = link => remote.cast(new URL(link, location.href).href)
  document.addEventListener('click', e => {
    const link = e.target.closest?.('a[href]')?.getAttribute('href')
    if (link && send(link)) { e.preventDefault(); e.stopImmediatePropagation() }
  }, true)
  document.addEventListener('play', e => e.target.pause?.(), true)
  const videos = document.getElementsByTagName('video')
  let open = ''
  setInterval(() => {
    for (const v of videos) if (!v.paused) v.pause()
    // A video's page that came up in another way: to the car, and back to the list.
    if (!/^\/(watch|shorts\/)/.test(location.pathname)) open = ''
    else if (open !== location.href) { open = location.href; if (send(open)) history.back() }
  }, 300)

  // Shorts have no place in the car.
  const dress = () => {
    if (document.getElementById('phone-css') || !document.documentElement) return
    document.documentElement.append(Object.assign(document.createElement('style'), { id: 'phone-css', textContent: 'ytm-pivot-bar-item-renderer:has(.pivot-shorts){display:none!important}' }))
  }
  dress()
  document.addEventListener('DOMContentLoaded', dress)

  const NAMES = {{names}}
  const SHAPES = {
    get: 'M480,640L280,440l56,-58 104,104v-326h80v326l104,-104 56,58 -200,200ZM240,800q-33,0 -56.5,-23.5T160,720v-120h80v120h480v-120h80v120q0,33 -23.5,56.5T720,800L240,800Z',
    done: 'M382,720L154,492l57,-57 171,171 367,-367 57,57 -424,424Z',
  }
  let saved = new Set()
  const draw = (button, id) => {
    const state = saved.has(id) ? 'done' : 'get'
    if (button.dataset.state === state) return
    button.dataset.state = state
    button.setAttribute('aria-label', NAMES[state])
    // Made part by part: the page allows no HTML from strings.
    const make = (name, values) => { const e = document.createElementNS('http://www.w3.org/2000/svg', name); for (const k in values) e.setAttribute(k, values[k]); return e }
    const svg = make('svg', { viewBox: '0 0 960 960', width: 24, height: 24, fill: 'currentColor' })
    svg.append(make('path', { d: SHAPES[state] }))
    button.replaceChildren(svg)
  }
  const create = menu => {
    const button = document.createElement('button')
    button.className = 'car-get'
    button.style.cssText = 'flex:none;display:flex;align-items:center;justify-content:center;width:48px;height:48px;margin:0;padding:12px;border:0;background:none'
    button.addEventListener('click', e => {
      e.preventDefault()
      e.stopImmediatePropagation()
      const id = button.dataset.video
      if (remote.download(id)) { saved.add(id); draw(button, id) }
    }, true)
    const look = getComputedStyle(menu), title = menu.previousElementSibling
    button.style.color = getComputedStyle(menu.querySelector('button') || menu).color
    menu.before(button)
    // On the start page the menu floats in the corner: the button beside it, and the title makes room, once.
    if (look.position === 'absolute') {
      const px = value => parseFloat(value) || 0
      Object.assign(button.style, { position: 'absolute', top: px(look.top) + (menu.offsetHeight - 48) / 2 + 'px', right: px(look.right) + menu.offsetWidth + 'px' })
      if (title && !title.dataset.carRoom) { title.dataset.carRoom = 1; title.style.paddingRight = px(getComputedStyle(title).paddingRight) + 48 + 'px' }
    }
    return button
  }
  const scan = () => {
    for (const menu of document.querySelectorAll('.ytLockupMetadataViewModelMenuButton,.media-item-menu,.YtmCompactMediaItemMenu')) {
      const card = menu.closest('yt-lockup-view-model,ytm-media-item,ytm-compact-video-renderer')
      if (!card || card.closest('ad-slot-renderer')) continue
      const id = /[?&]v=([\w-]{11})/.exec(card.querySelector('a[href*="/watch?v="]')?.getAttribute('href'))?.[1]
      // Only what has a length: a short, a live stream or a premiere has none on its picture.
      const video = id && [...card.querySelectorAll('badge-shape')].some(b => /^\d+(:\d\d)+$/.test(b.textContent.trim()))
      let button = menu.previousElementSibling
      if (!button?.classList.contains('car-get')) button = null
      if (!video) { button?.remove(); continue }
      button ??= create(menu)
      button.dataset.video = id // the page reuses its cards for other videos
      draw(button, id)
    }
  }
  // Only after the page changed, at most once a second, and when it has time; a busy page never says so, so not for long.
  let due = 0
  const later = () => { due ||= setTimeout(() => (window.requestIdleCallback || setTimeout)(() => { due = 0; if (!document.hidden) scan() }, { timeout: 1000 }), 700) }
  const watch = () => { new MutationObserver(later).observe(document.documentElement, { childList: true, subtree: true, characterData: true }); later() }
  document.documentElement ? watch() : document.addEventListener('DOMContentLoaded', watch)
  document.addEventListener('visibilitychange', later)
  window.__phone = { saved: ids => { saved = new Set(ids); later() } }
  try { __phone.saved(JSON.parse(remote.saved())) } catch {}
})()
