// YouTube Music in the car: the app hears which song plays and how far it is, and gets its words.
(() => {
  if (window !== top || window.__car) return
  //#include player.js
  // Hidden under the app's lyrics (car-covered) the page draws nothing.
  dress('{{css}}' + 'a[href*="accounts.google.com"],ytmusic-open-app-promo-renderer,ytmusic-mealbar-promo-renderer{display:none!important}' +
    '.car-covered body *{visibility:hidden!important;animation:none!important}')
  // The lists come with covers of 60 px: a larger one as each of them loads.
  document.addEventListener('load', e => {
    const i = e.target, small = i.tagName === 'IMG' && i.closest('ytmusic-carousel') && /=w(\d+)-h\d+/.exec(i.src)
    if (small && small[1] < 200) i.src = i.src.replace(small[0], '=w400-h400')
  }, true)

  // The words as YouTube Music's own app asks for them: its answer has the time of each line, the web's never does.
  const words = async id => {
    const context = ytcfg.get('INNERTUBE_CONTEXT'), key = ytcfg.get('INNERTUBE_API_KEY')
    const ask = async (what, body) => (await fetch('/youtubei/v1/' + what + '?prettyPrint=false&key=' + key, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(body) })).json()
    const [page] = /MPLYt[\w-]+/.exec(JSON.stringify(await ask('next', { context, videoId: id }))) || []
    if (!page) return []
    const answer = await ask('browse', { context: { client: { ...context.client, clientName: 'ANDROID_MUSIC', clientVersion: '7.21.50' } }, browseId: page })
    const find = (o, name) => {
      if (!o || typeof o !== 'object') return null
      if (o[name]) return o[name]
      for (const inner of Object.values(o)) { const found = find(inner, name); if (found) return found }
      return null
    }
    const timed = find(answer, 'timedLyricsData')
    if (timed) return timed.map(l => [l.cueRange ? +l.cueRange.startTimeMilliseconds : -1, l.lyricLine || ''])
    const plain = find(answer, 'description')?.runs?.[0]?.text
    return plain ? plain.split('\n').map(line => [-1, line]) : []
  }

  let was = null, sung = ''
  follow(() => {
    const p = player(), v = video(), on = playing(v), { video_id: id, title, author } = about(p)
    if (on !== was) { was = on; droid.playing(on) }
    if (!id || !title) return
    const ad = p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting')
    if (!ad && sung !== id) { sung = id; words(id).catch(() => []).then(lines => droid.words(id, JSON.stringify(lines))) }
    const cover = document.querySelector('ytmusic-player-bar img.image,img.ytmusicTrackInfoThumbnail')?.src || ''
    const ms = s => isFinite(s) ? Math.round(s * 1000) : 0
    tell('song', id, title, (author || '').replace(/ - Topic$/, ''), cover.startsWith('https:') ? cover.replace(/=w\d+-h\d+/, '=w544-h544') : 'https://i.ytimg.com/vi/' + id + '/mqdefault.jpg',
      ms(v?.currentTime || 0), ms(v?.duration || 0), ad)
    if (ad) skipAd(v)
  })

  // The page's buttons know its queue, the player doesn't. There are two layouts.
  const press = name => { const b = document.querySelector(`:is(ytmusic-player-bar,ytmusic-player-controls) .${name}-button`); (b?.querySelector('button') || b)?.click() }
  window.__car = {
    ...buttons,
    next: () => press('next'),
    previous: () => press('previous'),
    options: news => { Object.assign(options, news) },
    strips: () => {},
    covered: on => { document.documentElement.classList.toggle('car-covered', on) },
  }
})()
