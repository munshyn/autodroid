// Any other website in the car, in each of its frames: a site's player often is a page of another one. The app hears what the largest video
// does, and works it with `carSite`, which takes and gives text only.
(() => {
  const above = location.ancestorOrigins, whole = above.length ? above[above.length - 1] : location.origin
  if (!window.carSite || /^https:\/\/([\w-]+\.)*youtube\.com$/.test(whole) || !/^https?:$/.test(location.protocol)) return
  const frame = Math.random().toString(36).slice(2)
  const playing = v => !v.paused && !v.ended
  const size = v => { const r = v.getBoundingClientRect(); return r.width * r.height }
  // Small ones without sound are decoration.
  const real = v => size(v) > innerWidth * innerHeight / (v.muted ? 4 : 50)
  const rank = v => (playing(v) ? 2e9 : 0) + (v.muted ? 0 : 1e9) + size(v)
  // Parts of a page may be closed to the rest of it: they are noted as they are made.
  const roots = [document]
  const attach = Element.prototype.attachShadow
  Element.prototype.attachShadow = function (how) { const root = attach.call(this, how); roots.push(root); listen(root); return root }
  const inPage = root => root === document || root.host.isConnected
  const video = () => roots.filter(inPage).flatMap(root => [...root.querySelectorAll('video')]).filter(real).sort((a, b) => rank(b) - rank(a))[0]

  let said = ''
  const look = () => {
    const v = video()
    if (!v && !said) return
    const m = navigator.mediaSession?.metadata
    const now = v ? {
      frame, video: true, on: playing(v), at: v.currentTime || 0, length: isFinite(v.duration) ? v.duration : 0, rate: v.playbackRate, tall: v.videoHeight > v.videoWidth, title: m?.title || (above.length ? '' : document.title),
      art: m?.artwork?.at(-1)?.src || v.poster || document.querySelector('meta[property="og:image"]')?.content || '',
    } : { frame, video: false }
    const text = JSON.stringify(now)
    // While it plays the app wants to hear of it, or it takes the frame for gone.
    if (text !== said || now.on) carSite.postMessage(text)
    said = v ? text : ''
  }
  setInterval(look, 500)

  function listen(root) {
    for (const event of ['play', 'playing', 'volumechange', 'pause', 'ended', 'seeked', 'loadedmetadata']) {
      root.addEventListener(event, e => { if (e.target.tagName === 'VIDEO') look() }, true)
    }
  }
  listen(document)

  // A touched text box: the car's keyboard fills it, as the page has none. Passwords are for the phone, where nobody reads along.
  let field = null
  const boxed = e => {
    const t = e.composedPath()[0]
    const box = t?.tagName === 'TEXTAREA' || t?.tagName === 'INPUT' && ['text', 'search', 'url', 'email', 'tel', 'number'].includes(t.type)
    if (!box || t.disabled || !navigator.userActivation?.isActive) return
    // One that only opens another box can't be written in itself.
    if (t.readOnly) return
    field = t
    carSite.postMessage(JSON.stringify({ frame, field: t.placeholder || t.getAttribute('aria-label') || '', words: t.value }))
  }
  // The second is for one that has the focus already.
  for (const event of ['focusin', 'click']) document.addEventListener(event, boxed, true)
  // As by hand: the words, then the enter key, which sends the form if the page has no other use for it.
  const type = words => {
    const t = field
    if (!t?.isConnected) return
    const area = t.tagName === 'TEXTAREA'
    t.focus()
    // Frameworks put a setter of their own on the box and would take this for old news.
    Object.getOwnPropertyDescriptor((area ? HTMLTextAreaElement : HTMLInputElement).prototype, 'value').set.call(t, words)
    t.dispatchEvent(new InputEvent('input', { bubbles: true, composed: true, data: words, inputType: 'insertText' }))
    t.dispatchEvent(new Event('change', { bubbles: true }))
    const key = name => t.dispatchEvent(new KeyboardEvent(name, { key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true, composed: true }))
    const free = key('keydown') && key('keypress')
    key('keyup')
    const form = t.form
    // A form with a password isn't complete yet, and enter in a larger box is a new line.
    if (!free || !form || form.querySelector('input[type=password]') || area && t.getAttribute('role') !== 'combobox') return
    const button = [...form.elements].find(e => e.type === 'submit')
    button ? button.click() : form.requestSubmit()
  }

  // Ad boxes: the app knows the rules, the page which names there are in it.
  const sheet = new CSSStyleSheet(), rules = new Set(), told = new Set()
  let names = []
  const name = e => {
    if (e.id && !told.has('#' + e.id)) { told.add('#' + e.id); names.push('#' + e.id) }
    for (const c of e.classList || []) if (!told.has('.' + c)) { told.add('.' + c); names.push('.' + c) }
  }
  const ask = () => { if (names.length) { carSite.postMessage(JSON.stringify({ frame, names })); names = [] } }
  const hide = what => {
    for (const s of what.split('\n')) if (!rules.has(s)) { rules.add(s); try { sheet.insertRule(s + '{display:none!important}') } catch {} }
    if (!document.adoptedStyleSheets.includes(sheet)) document.adoptedStyleSheets = [...document.adoptedStyleSheets, sheet]
  }
  let asking = 0
  new MutationObserver(all => {
    for (const m of all) {
      if (m.type === 'attributes') name(m.target)
      else for (const n of m.addedNodes) if (n.nodeType === 1) { name(n); n.querySelectorAll('[class],[id]').forEach(name) }
    }
    if (names.length && !asking) asking = setTimeout(() => { asking = 0; ask() }, 60)
  }).observe(document, { subtree: true, childList: true, attributeFilter: ['class', 'id'] })
  // A frame whose page was stopped leaves no hole.
  addEventListener('message', e => {
    if (e.data === 'car-stopped') for (const f of document.querySelectorAll('iframe')) if (f.contentWindow === e.source) f.style.setProperty('display', 'none', 'important')
  }, true)

  const by = (v, s) => { v.currentTime = Math.min(Math.max(0, v.currentTime + s), v.duration || Infinity) }
  const can = {
    hide: (v, what) => hide(what),
    type: (v, words) => type(words),
    play: v => { v?.play() },
    pause: v => { v?.pause() },
    toggle: v => { v && (v.paused ? v.play() : v.pause()) },
    to: (v, s) => { if (v) v.currentTime = s },
    by: (v, s) => { if (v) by(v, s) },
    previous: v => { if (v) v.currentTime = 0 },
  }
  carSite.onmessage = e => { const [, what, value] = /^(\w+)\((.*)\)$/.exec(e.data) || []; if (Object.hasOwn(can, what || '')) { can[what](video(), value ? JSON.parse(value) : undefined); look() } }
  carSite.postMessage(JSON.stringify({ frame, hello: true }))
})()
