// Runs at the start of every www.google.com document in the car's map pane, before the page's own scripts. Google Maps'
// web page gives the map, traffic, search and routes; this script hides its phone panels and lays it out as Google Maps
// is on Android Auto, for a car only: a full map, a search pill, a trip card (time, distance, arrival) and Start.
// - navigator.geolocation answers with the positions the app feeds through __ytaPos (the phone's GPS), so the map
//   follows the car
// - "Start" follows the car (class yta-drive) and asks for a fresh route every 4 minutes, for the traffic
// - look (dark, light, satellite) and traffic follow the app's settings
// - searching asks the app for the car keyboard: the car display has none
// - a place or a list of places to pick from keeps Google's own panels (class yta-raw)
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
  const root = document.documentElement, cls = root.classList
  window.__ytaRecenter = () => { touched = 0; cls.remove('yta-moved'); recenter() }
  let routedAt = 0
  const drive = window.__ytaDrive = on => {
    cls.toggle('yta-drive', on)
    routedAt = Date.now()
    if (on) setTimeout(recenter, 300)
    else if (trip) location.reload() // back to the whole route
  }
  const CSS = `
.ml-persistent-promo-banner{display:none!important}#app{top:0!important;height:100%!important}
html.yta-dark #app{filter:invert(.9) hue-rotate(180deg)}
html.yta-dark #app img[src*=googleusercontent]{filter:invert(1) hue-rotate(180deg)}
html:not(.yta-raw) #app>div:not([data-yta-map]){display:none!important}
html:not(.yta-raw) #app>div[data-yta-map]{transform:none!important;max-height:none!important;max-width:none!important;height:100%!important}
#yta{--card:#fff;--ink:#202124;--soft:#5f6368;--go:#188038;--blue:#1a73e8;--on:#fff;position:fixed;inset:0;z-index:99999;
pointer-events:none;font:500 17px/1.25 "Google Sans",Roboto,sans-serif;color:var(--ink)}
html:not(.yta-light) #yta{--card:#1f2023;--ink:#e8eaed;--soft:#a5a9ae;--go:#81c995;--blue:#a8c7fa;--on:#062e6f}
#yta>*{position:absolute;pointer-events:auto;background:var(--card);color:inherit;border:0;font:inherit;display:none;box-sizing:border-box;box-shadow:0 1px 4px rgba(0,0,0,.4)}
#yta-trip button{border:0;font:inherit;color:inherit;background:none;padding:0}
#yta svg{width:24px;height:24px;fill:none;stroke:currentColor;stroke-width:2;stroke-linecap:round;stroke-linejoin:round;flex:none}
#yta-search{left:12px;top:12px;height:52px;border-radius:26px;padding:0 22px 0 16px!important;align-items:center;gap:10px}
#yta-center{right:12px;bottom:12px;height:52px;border-radius:26px;padding:0 20px 0 14px!important;align-items:center;gap:8px;color:var(--blue)!important}
#yta-trip{left:12px;right:12px;bottom:12px;border-radius:16px;padding:12px 12px 12px 18px;align-items:center;gap:8px}
#yta-trip div{flex:1;min-width:0}#yta-trip b{display:block;font-size:26px;line-height:1.1;font-weight:500;color:var(--go);white-space:nowrap}
#yta-trip span{display:block;font-size:16px;color:var(--soft);white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:3px}
#yta-trip button{height:56px;border-radius:28px;display:flex;align-items:center;justify-content:center;flex:none}
#yta-start{background:var(--blue)!important;color:var(--on)!important;padding:0 24px!important;font-size:18px!important}
#yta-close{width:52px}
html.yta-drive #yta-start,html:not(.yta-trip) #yta-start{display:none!important}html.yta-drive #yta-trip{right:auto;padding:9px 6px 9px 18px}
html:not(.yta-raw):not(.yta-route):not(.yta-drive) #yta-search{display:flex}
html.yta-moved:not(.yta-raw):not(.yta-route) #yta-center,html.yta-moved.yta-drive #yta-center{display:flex}
html.yta-moved.yta-drive #yta-center{bottom:96px}
html.yta-route:not(.yta-raw) #yta-trip,html.yta-drive #yta-trip{display:flex}`
  // The trip from the page's own route panel ("22 min (25.2 km)").
  let trip = null, dirSince = Date.now()
  const readTrip = () => {
    const t = (document.querySelector('.ml-pane-container')?.textContent || '').match(/((?:\d+\s*(?:day|hr|h|min)\w*\s*)+)\(([\d.,]+\s*k?m)\)/i)
    if (!t) return null
    const part = u => +(t[1].match(new RegExp('(\\d+)\\s*' + u, 'i')) || [0, 0])[1]
    return { minutes: part('day') * 1440 + part('h') * 60 + part('min'), km: t[2] }
  }
  const el = (tag, id, text, icon) => {
    const e = document.createElement(tag)
    if (id) e.id = id
    if (icon) {
      const N = 'http://www.w3.org/2000/svg', g = document.createElementNS(N, 'svg'), d = document.createElementNS(N, 'path')
      g.setAttribute('viewBox', '0 0 24 24'); d.setAttribute('d', icon); g.appendChild(d); e.appendChild(g)
    }
    if (text) e.appendChild(document.createTextNode(text))
    return e
  }
  let time, detail
  const build = () => {
    const s = document.createElement('style'); s.textContent = CSS; document.head.appendChild(s)
    const ui = el('div', 'yta'), search = el('button', 'yta-search', 'Search', 'M10.5 4a6.5 6.5 0 1 0 0 13 6.500 6.500 0 0 0 0-13M15.500 15.500L20 20')
    const center = el('button', 'yta-center', 'Re-center', 'M12 3l7 17-7-4-7 4z')
    const card = el('div', 'yta-trip'), text = el('div'), start = el('button', 'yta-start', 'Start')
    const close = el('button', 'yta-close', '', 'M6 6l12 12M18 6L6 18')
    text.append(time = el('b'), detail = el('span')); card.append(text, start, close); ui.append(search, center, card)
    search.onclick = () => ytaMap.search()
    center.onclick = window.__ytaRecenter
    start.onclick = () => drive(true)
    // Closing a trip under way shows its route; closing that goes back to the map around the car.
    close.onclick = () => cls.contains('yta-drive') ? drive(false) : ytaMap.home()
    document.body.appendChild(ui)
  }
  const showTrip = () => {
    if (!trip) return
    const now = Date.now()
    const left = Math.max(1, Math.round((trip.arrive - now) / 60000)), h = Math.floor(left / 60)
    time.textContent = (h ? h + ' hr ' : '') + (left % 60 || !h ? left % 60 + ' min' : '')
    const at = new Date(trip.arrive).toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' })
    detail.textContent = trip.km + ' \u00b7 ' + at
  }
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
    if (cls.contains('yta-drive')) sessionStorage.ytaDrive = 1
    const rest = data.replace(/!3m1!1e3(?!\d)/, '').replace('!5m1!1e1', '')
    const next = (satellite ? '!3m1!1e3' : '') + rest + (traffic ? '!5m1!1e1' : '')
    location.replace(base + (next ? '/data=' + next : ''))
  }
  const tick = () => {
    if (!document.body || !document.head) return
    if (!document.getElementById('yta')) build()
    document.querySelector('button[jsaction*="dismiss_action"]')?.click()
    // The panel that holds the map: tiles, or the dot of the car's position.
    if (!document.querySelector('[data-yta-map]')) {
      const map = [...document.querySelectorAll('#app>div')]
        .find(d => d.querySelector('canvas') || [...d.querySelectorAll('img')].some(i => /\/maps\/vt|\/kh\?/.test(i.src)))
      if (map) {
        map.setAttribute('data-yta-map', '')
        // Hidden until now, so the map may have started at size 0 and drawn a single tile: it measures again on resize.
        for (const ms of [0, 1000, 3000]) setTimeout(() => dispatchEvent(new Event('resize')), ms)
      }
    }
    const look = ytaMap.look()
    cls.toggle('yta-dark', look === 'dark')
    cls.toggle('yta-light', look === 'light')
    layers(look === 'satellite', ytaMap.traffic())
    const path = location.pathname, dir = path.startsWith('/maps/dir')
    if (!dir) { trip = null; dirSince = Date.now(); cls.remove('yta-drive') }
    const read = dir && readTrip()
    if (read && !trip) trip = { ...read, arrive: Date.now() + read.minutes * 60000 }
    cls.toggle('yta-route', dir)
    cls.toggle('yta-raw', /^\/maps\/(place|search)/.test(path))
    // No trip after 8 s: a name several places share ("Petronas") gives no route. Its search lists them to pick from.
    if (dir && last && !trip && Date.now() - dirSince > 8000) {
      const to = path.split('/')[4], at = last.coords
      if (to) { dirSince = Date.now(); location.replace(`/maps/search/${to}/@${at.latitude},${at.longitude},14z?hl=en`) }
    }
    if (dir && !trip) { time.textContent = 'Finding route'; detail.textContent = '' }
    cls.toggle('yta-trip', !!trip)
    showTrip()
    if (last && !centered && document.querySelector('button[jsaction*="fab.myLocation"]')) {
      centered = true
      if (sessionStorage.ytaDrive) { delete sessionStorage.ytaDrive; drive(true) } else if (!dir && !cls.contains('yta-raw')) recenter()
    }
    // A map moved by hand goes back to the car after 12 s while driving.
    if (touched && Date.now() - touched > 12000 && cls.contains('yta-drive')) window.__ytaRecenter()
    if (cls.contains('yta-drive') && !touched && Date.now() - routedAt > 240000) { sessionStorage.ytaDrive = 1; location.reload() }
  }
  setInterval(tick, 700)
  window.__ytaMoved = () => { touched = Date.now(); cls.add('yta-moved') }
  // The first event of the tap acts: cancelling it keeps the page (and the click) from doing its own thing.
  let acted = 0, tapped = 0
  const act = f => { if (Date.now() - acted > 700) f(); acted = Date.now() }
  for (const type of ['pointerdown', 'touchstart', 'mousedown', 'click']) document.addEventListener(type, e => {
    tapped = Date.now()
    const place = location.pathname.startsWith('/maps/place/')
    if (!e.target.closest?.('[jsaction*="directions.navigate"]') &&
      !(place && e.target.closest?.('button')?.innerText.trim().endsWith('Start'))) return
    e.preventDefault(); e.stopImmediatePropagation()
    // On a place's page there is no route yet: show it first.
    act(() => place ? location.assign('/maps/dir//' + location.pathname.split('/')[3] + '/?hl=en') : drive(true))
  }, { capture: true, passive: false })
  // A tap that lands in a text field, directly or through "Find a place".
  document.addEventListener('focusin', e => {
    if (Date.now() - tapped > 2000 || !e.target.matches?.('input,textarea')) return
    e.target.blur()
    act(() => ytaMap.search())
  }, true)
})()
