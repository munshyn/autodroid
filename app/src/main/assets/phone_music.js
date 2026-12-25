// YouTube Music on the phone: a song that is tapped, or that starts in another way (Play all), plays in the car.
(() => {
  if (window !== top || window.__phone) return
  window.__phone = { saved: () => {} }
  dress()
  document.addEventListener('play', e => e.target.pause?.(), true)
  document.addEventListener('click', e => {
    const song = e.target.closest?.('a[href*="watch?v="]')
    if (song && remote.cast(song.href)) { e.preventDefault(); e.stopImmediatePropagation() }
  }, true)
  const videos = document.getElementsByTagName('video')
  let sent = ''
  setInterval(() => {
    for (const v of videos) if (!v.paused) v.pause()
    const id = document.getElementById('movie_player')?.getVideoData?.()?.video_id
    if (id && id !== sent) { sent = id; remote.cast('https://music.youtube.com/watch?v=' + id) }
  }, 300)

  function dress() {
    const add = () => {
      if (document.getElementById('car-css') || !document.documentElement) return
      document.documentElement.append(Object.assign(document.createElement('style'), { id: 'car-css', textContent: '{{css}}' }))
    }
    add()
    document.addEventListener('DOMContentLoaded', add)
  }
  document.addEventListener('load', e => {
    const i = e.target, small = i.tagName === 'IMG' && i.closest('ytmusic-carousel') && /=w(\d+)-h\d+/.exec(i.src)
    if (small && small[1] < 200) i.src = i.src.replace(small[0], '=w400-h400')
  }, true)
})()
