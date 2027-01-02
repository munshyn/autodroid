// YouTube Music in the car: the app hears which song plays and how far it is, and gets its words.
(() => {
  if (window !== top || window.__car) return
  //#include player.js
  //#include lists.js
  dress('{{css}}')

  // The words as YouTube Music's own app asks for them: its answer has the time of each line, the web's never does.
  const ask = async (what, body, query = '', stranger = false) => {
    const send = async own => fetch('/youtubei/v1/' + what + '?prettyPrint=false&key=' + ytcfg.get('INNERTUBE_API_KEY') + query,
      { method: 'POST', headers: { 'content-type': 'application/json', ...own }, credentials: stranger ? 'omit' : 'same-origin', body: JSON.stringify(body) })
    const own = stranger ? null : await account()
    let r = await send(own)
    if (r.status === 401 && own) r = await send(null)
    if (!r.ok) throw new Error(r.status)
    return r.json()
  }
  // Who is signed in, as the page's own requests say it: without this the answer is that for a stranger.
  const account = async () => {
    const id = /(?:^|; )(?:SAPISID|__Secure-3PAPISID)=([^;]+)/.exec(document.cookie)?.[1]
    if (!id) return null
    const now = Math.floor(Date.now() / 1000), sum = await crypto.subtle.digest('SHA-1', new TextEncoder().encode([now, id, location.origin].join(' ')))
    const head = { authorization: 'SAPISIDHASH ' + now + '_' + [...new Uint8Array(sum)].map(b => b.toString(16).padStart(2, '0')).join(''), 'x-goog-authuser': ytcfg.get('SESSION_INDEX') || '0' }
    const page = ytcfg.get('DELEGATED_SESSION_ID')
    return page ? { ...head, 'x-goog-pageid': page } : head
  }

  // For them the page is a stranger first: they are asked for as by the Android app, and with a website's account YouTube may refuse that.
  const words = async id => {
    let failed = null, plain = null
    for (const stranger of [true, false]) {
      if (!stranger && !await account()) break
      try {
        const lines = await wordsAs(id, stranger)
        if (lines.some(l => l[0] >= 0)) return lines
        if (!plain?.length) plain = lines
      } catch (e) { failed = e }
    }
    if (!plain) throw failed
    return plain
  }
  const wordsAs = async (id, stranger) => {
    const context = ytcfg.get('INNERTUBE_CONTEXT')
    const [page] = /MPLYt[\w-]+/.exec(JSON.stringify(await ask('next', { context: stranger ? { client: context.client } : context, videoId: id }, '', stranger))) || []
    if (!page) return []
    const answer = await ask('browse', { context: { client: { ...context.client, clientName: 'ANDROID_MUSIC', clientVersion: '7.21.50' } }, browseId: page }, '', stranger)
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
  // A car is often without a signal just then: it asks again while the song lasts.
  const sing = async id => {
    for (const wait of [3, 10, 30, 0]) {
      try { return droid.words(id, JSON.stringify(await words(id))) } catch { if (wait === 3) droid.words(id, '[]') }
      if (!wait) return
      await new Promise(done => setTimeout(done, wait * 1000))
      if (sung !== id) return
    }
  }

  // ---- a song and its video: the page's own switch where it has the pair, or else a search for the other one

  const layout = () => document.querySelector('ytmusic-app-layout')
  const opened = () => !!layout()?.hasAttribute('player-page-open')
  const showsVideo = () => !!document.querySelector('ytmusic-player-page[video-mode]')
  const pair = () => { const t = document.querySelector('ytmusic-av-toggle'); return t && !t.hasAttribute('toggle-disabled') ? t : null }
  const flip = video => { const t = pair(); t?.querySelector(video ? '.video-button' : '.song-button')?.click(); return !!t }
  let wantsVideo = options.songs === 'video', flipped = ''

  const plain = text => (text || '').toLowerCase().replace(/[(\[][^)\]]*[)\]]/g, ' ').replace(/\b(official|music|lyrics?|video|audio|mv)\b/g, ' ').replace(/[^\p{L}\p{N}]+/gu, ' ').trim()
  // The search's row with the same song by the same artist; null rather than another song.
  const match = (rows, title, author) => {
    const joined = text => plain(text).replace(/ /g, ''), whole = joined(title)
    const by = joined((author || '').replace(/ - Topic$/, '').replace(/VEVO$/i, ''))
    return rows.find(r => {
      const theirs = joined(r.by)
      if (!theirs || !(by && (theirs.includes(by) || by.includes(theirs))) && !whole.includes(theirs)) return false // a label's channel has the artist in the title
      const [mine, other] = [whole, joined(r.title)].map(t => t.replace(theirs, '').replace(by, ''))
      return mine && other && (mine.includes(other) || other.includes(mine))
    })?.id || null
  }
  const runs = (row, n) => row.flexColumns?.[n]?.musicResponsiveListItemFlexColumnRenderer?.text?.runs || []
  // The songs of a search's answer. The artist comes first in a row's second column, and only at times with a link.
  const found = answer => {
    const rows = []
    const walk = o => {
      if (!o || typeof o !== 'object') return
      const row = o.musicResponsiveListItemRenderer, id = row?.playlistItemData?.videoId
      if (id) return rows.push({ id, title: runs(row, 0).map(r => r.text).join(''), by: runs(row, 1).find((r, n, all) => r.navigationEndpoint || !all.some(a => a.navigationEndpoint))?.text || '' })
      Object.values(o).forEach(walk)
    }
    walk(answer)
    return rows
  }
  const other = async video => {
    const { title, author } = about(player())
    const answer = await ask('search', { context: ytcfg.get('INNERTUBE_CONTEXT'), query: title + ' ' + (author || '').replace(/ - Topic$/, ''), params: video ? 'EgWKAQIQAWoKEAoQAxAEEAkQBQ%3D%3D' : 'EgWKAQIIAWoKEAoQAxAEEAkQBQ%3D%3D' })
    return match(found(answer), title, author)
  }
  // The last answer is kept: the phone asks whether there is one before anybody wants it.
  let known = {}
  const counterpart = async video => {
    const now = about(player()).video_id, key = now + video
    if (known.key !== key) { const id = await other(video); known = { key, id: id === now ? null : id } }
    return known.id
  }
  // Tells the app if the song that plays has a video.
  const look = async () => {
    const id = about(player()).video_id
    if (id && (showsVideo() || pair() || await counterpart(true).catch(() => new Promise(done => setTimeout(done, 5000)).then(() => about(player()).video_id === id ? counterpart(true) : null)).catch(() => null)) && about(player()).video_id === id) droid.video(id)
  }
  const change = () => opened() ? turn(!(showsVideo() && wantsVideo)) : openPlayer()
  // What was asked for last counts: a search that is still on ends for nothing, and one on its way (`moving`) is taken back once it is here.
  let asked = 0, moving = null
  const forget = () => { asked++; moving = null }
  const turn = async video => {
    openPlayer()
    const from = about(player()).video_id, wanted = wantsVideo, on = showsVideo()
    wantsVideo = video
    if (moving && (moving.from === from || moving.to === from) && Date.now() < moving.until) return
    forget()
    const mine = asked
    if (video === (on && wanted)) { if (wanted !== on && !video) flip(false); return }
    if (video && on) return
    flipped = from
    if (flip(video)) return
    const to = await counterpart(video).catch(() => null)
    if (mine !== asked || about(player()).video_id !== from) return
    if (to) { start({ videoId: to }); moving = { from, to, video, until: Date.now() + 10000 } }
    else if (video) { wantsVideo = false; droid.noOther() } // a video without a song goes on under its words
  }
  // The page's player bar is hidden, but its buttons work. Once the page was beside another app it has a second bar, and the last one works.
  const playerBar = () => [...document.querySelectorAll('ytmusic-player-bar')].pop()
  const arrow = () => playerBar()?.querySelector('.toggle-player-page-button') || document.querySelector('ytmusic-player-page .player-minimize-button')
  const openPlayer = () => { if (!opened()) arrow()?.click() }
  const closePlayer = () => { picked = 0; if (opened()) arrow()?.click() }

  // Plays what one of the app's lists has, or a song that the phone sent, without loading all of the page again. Should the page not play it, it is loaded.
  let starting = 0
  const start = song => {
    const app = document.querySelector('ytmusic-app'), id = song.videoId
    if (!app || !player()) return false
    forget()
    no.looks = 0
    clearTimeout(starting)
    const mine = picked = Date.now(), before = about(player()).video_id
    if (id && before === id) { player().playVideo?.(); openPlayer(); return true }
    const list = song.playlistId || 'RDAMVM' + id
    app.dispatchEvent(new CustomEvent('yt-navigate', { bubbles: true, composed: true, detail: { endpoint: id ? { watchEndpoint: { ...song, playlistId: list } } : { watchPlaylistEndpoint: song } } }))
    starting = setTimeout(() => { if (about(player()).video_id === before && picked === mine) location.href = '/watch?' + (id ? 'v=' + id + '&' : '') + 'list=' + list }, 5000)
    return true
  }
  // Somebody chose a song: its own page opens, however the page took it. One that only follows another doesn't open anything.
  let picked = 0

  // ---- what plays. The time is the player's: the video's own runs on into the next song, and through ads.

  follow(() => {
    const p = player(), state = p?.getPlayerState?.(), { video_id: id, title, author } = about(p)
    const on = state === 1 || state === 3 && !!was
    if (on !== was) { was = on; droid.playing(on) }
    refusal(p, on)
    if (!id || !title) return
    // The page has the new one's id first, and its view a second later.
    if (moving && moving.from !== id && (moving.to !== id || showsVideo() === moving.video || Date.now() > moving.until)) {
      const m = moving
      moving = null
      if (m.to === id && m.video !== wantsVideo) start({ videoId: m.from })
    }
    const ad = p.classList.contains('ad-showing') || p.classList.contains('ad-interrupting')
    if (!ad && sung !== id) { sung = id; sing(id); if (Date.now() - picked < 8000) { picked = 0; openPlayer() } }
    if (!ad && flipped !== id && pair()) { flipped = id; if (showsVideo() !== wantsVideo) flip(wantsVideo) }
    const isVideo = showsVideo() && wantsVideo
    document.documentElement.classList.toggle('car-video', isVideo && opened())
    tell('view', opened(), isVideo)
    const cover = (playerBar()?.querySelector('img.image') || document.querySelector('img.ytmusicTrackInfoThumbnail'))?.src || ''
    const ms = s => isFinite(s) ? Math.round(s * 1000) : 0
    tell('song', id, title, (author || '').replace(/ - Topic$/, ''), cover.startsWith('https:') ? cover.replace(/=w\d+-h\d+/, '=w544-h544') : 'https://i.ytimg.com/vi/' + id + '/mqdefault.jpg',
      ms(p.getCurrentTime()), ms(p.getDuration()), ad)
    if (ad) skipAd(video())
  })

  // The page's buttons know its queue, the player doesn't. There are two layouts.
  const press = name => { const b = playerBar()?.querySelector(`.${name}-button`) || document.querySelector(`ytmusic-player-controls .${name}-button`); (b?.querySelector('button') || b)?.click() }
  window.__car = {
    play: () => { player()?.playVideo?.() },
    pause: () => { player()?.pauseVideo?.() },
    toggle: () => { const p = player(); p && (p.getPlayerState() === 1 ? p.pauseVideo() : p.playVideo()) },
    to: seconds => { player()?.seekTo?.(seconds, true) },
    by: seconds => { const p = player(); if (p) p.seekTo(Math.min(Math.max(0, p.getCurrentTime() + seconds), p.getDuration() || Infinity), true) },
    next: () => { forget(); press('next') },
    previous: () => { forget(); press('previous') },
    options: news => { if (news.songs && news.songs !== options.songs) wantsVideo = news.songs === 'video'; Object.assign(options, news) },
    strips: () => {},
    covered: on => { document.documentElement.classList.toggle('car-covered', on) },
    start, change, turn, look, open: openPlayer, close: closePlayer,
    // One of YouTube Music's lists for the app, which asks with a number: a page, a search, or how one goes on (`more`).
    list: async (n, what) => {
      for (let i = 0; i < 100 && !window.ytcfg?.get?.('INNERTUBE_CONTEXT'); i++) await new Promise(done => setTimeout(done, 100))
      try {
        const { more, ...page } = what, search = 'query' in page || page.search
        const answer = more ? await ask(search ? 'search' : 'browse', { context: ytcfg.get('INNERTUBE_CONTEXT'), continuation: more }, '&type=next&ctoken=' + encodeURIComponent(more) + '&continuation=' + encodeURIComponent(more))
          : await ask(search ? 'search' : 'browse', { context: ytcfg.get('INNERTUBE_CONTEXT'), ...page })
        droid.list(n, JSON.stringify(lists.of(answer, search && !more && !page.params)))
      } catch (e) { console.warn('car', e); droid.list(n, '') }
    },
    match, found, lists,
  }
  droid.ready()
})()
