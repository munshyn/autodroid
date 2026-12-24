// Runs at the start of every www.google.com document in the car's map pane, before the page's own scripts.
// - navigator.geolocation answers with the positions the app feeds through __ytaPos (the phone's GPS), so the page's
//   own "my location" button works and the map follows the car
// - closes "Open the Google Maps app?" and hides the banner that asks the same
// - "Start" on a route shows only the map, following the car (class yta-drive); the x button goes back to the route
// - look (dark, light, satellite) and traffic follow the app's settings
// - a tap on a text field asks the app for the car keyboard: the car display has none
// ponytail: tied to Google Maps' mobile markup; re-check via chrome://inspect when the page changes
(() => {
  if (window.__ytaMap) return
  window.__ytaMap = 1
  let last = null, n = 0
  const watchers = new Map(), once = []
  Object.defineProperty(navigator, 'geolocation', { configurable: true, value: {
    getCurrentPosition(ok) { last ? setTimeout(() => ok(last), 0) : once.push(ok) },
    watchPosition(ok) { watchers.set(++n, ok); if (last) setTimeout(() => ok(last), 0); return n },
    clearWatch(id) { watchers.delete(id) },
  } })
  const recenter = () => document.querySelector('button[jsaction*="fab.myLocation"]')?.click()
  let centered = false, touched = 0
  window.__ytaPos = (latitude, longitude, accuracy, heading, speed) => {
    last = { coords: { latitude, longitude, accuracy, heading, speed, altitude: null, altitudeAccuracy: null }, timestamp: Date.now() }
    once.splice(0).forEach(f => f(last))
    watchers.forEach(f => f(last))
  }
  const root = document.documentElement
  window.__ytaRecenter = () => { touched = 0; recenter() }
  const drive = window.__ytaDrive = on => { root.classList.toggle('yta-drive', on); window.dispatchEvent(new Event('resize')); if (on) setTimeout(recenter, 300) }
  const CSS = 'html.yta-dark{filter:invert(.9) hue-rotate(180deg);background:#fff}html.yta-dark #yta-exit{background:#fff;color:#111}' +
    '.ml-persistent-promo-banner{display:none!important}#app{top:0!important;height:100%!important}' +
    'html.yta-drive .ml-directions-searchbox-parent,html.yta-drive .ml-searchbox-visibility-container,' +
    'html.yta-drive .ml-pane-container,html.yta-drive .ml-street-view-fab{display:none!important}' +
    // The page keeps the map clipped between its panels: with them gone it fills the pane.
    'html.yta-drive #app>div:has(canvas){transform:none!important;max-height:none!important;max-width:none!important;height:100%!important}' +
    '#yta-exit{display:none;position:fixed;left:10px;bottom:10px;width:52px;height:52px;border:0;border-radius:26px;z-index:99999;' +
    'background:#202124;color:#fff;font:26px/52px sans-serif;text-align:center}html.yta-drive #yta-exit{display:block}'
  // Satellite and traffic live in the page's address (!3m1!1e3 and !5m1!1e1); its own switches don't answer a scripted
  // click. Reloads once per change and per route; a page that drops them again is left alone.
  const layers = (satellite, traffic) => {
    const href = location.href.split('?')[0]
    if (document.readyState !== 'complete' || !/\/@[-\d.]+,/.test(href)) return
    const [base, data = ''] = href.split('/data=')
    if (/!3m1!1e3(?!\d)/.test(data) === satellite && data.includes('!5m1!1e1') === traffic) return
    const key = base.split('/@')[0] + satellite + traffic
    if (sessionStorage.ytaLayers === key) return
    sessionStorage.ytaLayers = key
    if (root.classList.contains('yta-drive')) sessionStorage.ytaDrive = 1
    const rest = data.replace(/!3m1!1e3(?!\d)/, '').replace('!5m1!1e1', '')
    const next = (satellite ? '!3m1!1e3' : '') + rest + (traffic ? '!5m1!1e1' : '')
    location.replace(base + (next ? '/data=' + next : ''))
  }
  const tick = () => {
    if (!document.body) return
    if (!document.getElementById('yta-exit')) {
      const s = document.createElement('style'); s.textContent = CSS; document.head.appendChild(s)
      const b = document.createElement('button'); b.id = 'yta-exit'; b.textContent = '\u2715'
      b.addEventListener('click', () => drive(false)); document.body.appendChild(b)
    }
    document.querySelector('button[jsaction*="dismiss_action"]')?.click()
    // Look and traffic from the app's settings; the page's own layer switches do the rest.
    const look = ytaMap.look()
    root.classList.toggle('yta-dark', look === 'dark')
    layers(look === 'satellite', ytaMap.traffic())
    if (last && !centered && document.querySelector('button[jsaction*="fab.myLocation"]')) {
      centered = true
      // A new route shows whole; the map alone, or a route under way, follows the car.
      if (sessionStorage.ytaDrive) { delete sessionStorage.ytaDrive; drive(true) } else if (!location.pathname.startsWith('/maps/dir')) recenter()
    }
    // While driving, a map moved by hand goes back to the car after 12 s.
    if (touched && Date.now() - touched > 12000) { touched = 0; if (root.classList.contains('yta-drive')) recenter() }
  }
  setInterval(tick, 700)
  window.__ytaMoved = () => { touched = Date.now() }
  // The first event of the tap acts: cancelling it keeps the page (and the click) from doing its own thing.
  let acted = 0, tapped = 0
  const act = f => { if (Date.now() - acted > 700) f(); acted = Date.now() }
  for (const type of ['pointerdown', 'touchstart', 'mousedown', 'click']) document.addEventListener(type, e => {
    tapped = Date.now()
    if (!e.target.closest?.('[jsaction*="directions.navigate"]')) return
    e.preventDefault(); e.stopImmediatePropagation()
    act(() => drive(true))
  }, { capture: true, passive: false })
  // A tap that lands in a text field, directly or through "Find a place".
  document.addEventListener('focusin', e => {
    if (Date.now() - tapped > 2000 || !e.target.matches?.('input,textarea')) return
    e.target.blur()
    act(() => ytaMap.search())
  }, true)
})()
