// YouTube Music on the phone: a song that is tapped, or that starts in another way (Play all), plays in the car.
(() => {
  if (window !== top || window.__phone) return
  window.__phone = { saved: () => {} }
  // The app's bar under the page has the car's player: the page's own would be a second one, which plays nothing.
  const dress = () => {
    if (document.getElementById('phone-css') || !document.documentElement) return
    document.documentElement.append(Object.assign(document.createElement('style'), { id: 'phone-css', textContent: '{{css}}' }))
  }
  dress()
  document.addEventListener('DOMContentLoaded', dress)
  let sent = '', pressed = 0
  document.addEventListener('play', e => {
    e.target.pause?.()
    // A play button for what the page has loaded already: there is no new song to see, but somebody wants it.
    if (Date.now() - pressed < 3000) { pressed = 0; sent = '' }
  }, true)

  // The song of a list's row or of a cover, as the page's own data has it; none for an album, a playlist or an artist.
  const song = item => {
    const d = item.data || {}, title = d.flexColumns?.[0]?.musicResponsiveListItemFlexColumnRenderer?.text?.runs || d.title?.runs
    return d.playlistItemData?.videoId || d.navigationEndpoint?.watchEndpoint?.videoId || d.onTap?.watchEndpoint?.videoId || title?.[0]?.navigationEndpoint?.watchEndpoint?.videoId
  }
  // Anywhere on it, at once: the page itself takes only the title, or starts its own player first, which nobody hears here.
  // A finger's tap comes twice, as the page's own `tap` and, unless that is stopped, as a click.
  let last = 0
  const chosen = e => {
    pressed = Date.now()
    const at = e.target, link = at.closest?.('a[href]')
    let url = link?.href.includes('watch?v=') ? link.href : ''
    if (!url) {
      const item = at.closest?.('ytmusic-responsive-list-item-renderer,ytmusic-two-row-item-renderer')
      if (!item || at.closest('ytmusic-menu-renderer,ytmusic-like-button-renderer,#checkbox-container,button,yt-icon-button') || link && !link.contains(item.querySelector('img'))) return
      const id = song(item)
      if (!id) return
      url = 'https://music.youtube.com/watch?v=' + id
    }
    const again = e.type === 'click' && e.timeStamp - last < 700
    if (again || remote.cast(url)) {
      if (e.type === 'tap') last = e.timeStamp
      e.preventDefault(); e.stopImmediatePropagation()
    }
  }
  document.addEventListener('tap', chosen, true)
  document.addEventListener('click', chosen, true)

  // Play all still opens the page's player, which isn't seen here, and with it the page makes its lists deaf to fingers (`inert`).
  const free = () => {
    const page = document.querySelector('ytmusic-app-layout')
    if (!page?.inert || !page.hasAttribute('player-page-open')) return
    document.querySelector('ytmusic-player-page .player-minimize-button')?.click()
    page.inert = false
  }

  const videos = document.getElementsByTagName('video')
  setInterval(() => {
    for (const v of videos) if (!v.paused) v.pause()
    free()
    // The side menu's way to YouTube Music's app, in any language.
    for (const entry of document.querySelectorAll('ytmusic-guide-entry-renderer')) entry.classList.toggle('phone-off', !!entry.data?.navigationEndpoint?.urlEndpoint?.url?.includes('//app.music.youtube.com'))
    // The page's own words for its search field, on the button that opens it.
    const field = document.querySelector('ytmusic-search-box input')?.placeholder
    const button = document.querySelector('ytmusic-search-box .search-button button')
    if (field && button && button.dataset.hint !== field) button.dataset.hint = field
    // A song's artists are enough: not how often it was played.
    for (const dot of document.querySelectorAll('ytmusic-carousel ytmusic-responsive-list-item-renderer .secondary-flex-columns yt-formatted-string > span:not(.phone-off)')) {
      if (dot.textContent.trim() === '•') for (let e = dot; e; e = e.nextElementSibling) e.classList.add('phone-off')
    }
    const id = document.getElementById('movie_player')?.getVideoData?.()?.video_id
    if (id && id !== sent) { sent = id; pressed = 0; remote.cast('https://music.youtube.com/watch?v=' + id) }
  }, 300)
})()
