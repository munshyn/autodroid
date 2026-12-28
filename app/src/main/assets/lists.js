// YouTube Music's own answers, made into what the app draws: shelves of songs (rows) and of cards, and what each of them plays or opens.
const lists = (() => {
  const text = t => t?.runs?.map(r => r.text).join('') ?? t?.simpleText ?? ''
  // The parts of a line like "Song • Artist • 3:20", without the length and what comes empty.
  const parts = t => text(t).split(' • ').map(s => s.trim()).filter(s => s && !/^\d+(:\d\d)+$/.test(s))
  const first = (o, name) => {
    if (!o || typeof o !== 'object') return null
    if (o[name]) return o[name]
    for (const inner of Object.values(o)) { const found = first(inner, name); if (found) return found }
    return null
  }
  const picture = o => {
    const all = first(o, 'thumbnails'), last = (all?.find(t => t.width >= 320) || all?.at(-1))?.url || ''
    return last.startsWith('//') ? 'https:' + last : last
  }
  const round = o => first(o, 'thumbnailCrop') === 'MUSIC_THUMBNAIL_CROP_CIRCLE'
  const keep = (o, ...names) => Object.fromEntries(names.filter(n => o[n] !== undefined).map(n => [n, o[n]]))
  // What a tap does: it plays (`play`, with its list, so the next song comes from there) or opens a page (`page`).
  const target = e => {
    const song = e?.watchEndpoint || e?.watchPlaylistEndpoint, page = e?.browseEndpoint, search = e?.searchEndpoint
    if (song) return { video: song.videoId || '', play: JSON.stringify(keep(song, 'videoId', 'playlistId', 'params', 'playlistSetVideoId', 'index')) }
    if (page) return { page: JSON.stringify(keep(page, 'browseId', 'params')) }
    if (search) return { page: JSON.stringify(keep(search, 'query', 'params')) }
    return null
  }

  const row = (r, mixed) => {
    if (r.musicItemRendererDisplayPolicy === 'MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT') return null
    const column = n => r.flexColumns?.[n]?.musicResponsiveListItemFlexColumnRenderer?.text
    const button = first(r.overlay, 'playNavigationEndpoint'), title = first(column(0), 'navigationEndpoint'), id = r.playlistItemData?.videoId
    // A row that opens a page (an artist, an album) also has a button to play it.
    const goes = r.navigationEndpoint?.browseEndpoint ? target(r.navigationEndpoint)
      : target(button?.watchEndpoint ? button : title) || target(title) || (id ? { video: id, play: JSON.stringify({ videoId: id }) } : null)
    const line = parts(column(1)), person = round(r.thumbnail)
    return goes && { title: text(column(0)), about: line.slice(0, !person && (mixed || goes.page) ? 2 : 1).join(' • '), by: (mixed && line[1]) || line[0] || '', art: picture(r.thumbnail), round: person, ...goes }
  }
  const card = r => {
    const goes = target(r.navigationEndpoint)
    const line = parts(r.subtitle), person = round(r.thumbnailRenderer)
    // Behind a video's channel comes how often it was seen, and that is all there is of an artist.
    return goes && { title: text(r.title), about: person ? '' : line.slice(0, goes.play ? 1 : 2).join(' • '), art: picture(r.thumbnailRenderer), round: person, ...goes }
  }
  const episode = r => {
    const goes = target(r.onTap)
    return goes && { title: text(r.title), about: parts(r.subtitle).slice(0, 1).join(''), art: picture(r.thumbnail), ...goes }
  }
  const link = r => { const goes = target(r.clickCommand); return goes && { title: text(r.buttonText), about: '', art: '', ...goes } }
  const item = (o, mixed) => {
    const made = o.musicResponsiveListItemRenderer ? row(o.musicResponsiveListItemRenderer, mixed) : o.musicTwoRowItemRenderer ? card(o.musicTwoRowItemRenderer)
      : o.musicMultiRowListItemRenderer ? episode(o.musicMultiRowListItemRenderer) : o.musicNavigationButtonRenderer ? link(o.musicNavigationButtonRenderer) : null
    return made?.title ? made : null
  }

  const SHELVES = ['musicCarouselShelfRenderer', 'musicShelfRenderer', 'musicPlaylistShelfRenderer', 'gridRenderer', 'itemSectionRenderer', 'musicShelfContinuation', 'musicPlaylistShelfContinuation', 'gridContinuation']
  const token = o => o?.nextContinuationData?.continuation || o?.continuationCommand?.token || first(o, 'token')

  const of = (answer, mixed = false) => {
    const out = { title: '', about: '', by: '', art: '', chips: [], shelves: [], more: '' }
    const add = (title, all) => {
      const items = all.map(o => item(o, mixed)).filter(Boolean)
      if (!items.length) return
      const kind = all.some(o => o.musicNavigationButtonRenderer) ? 'links' : all.some(o => o.musicTwoRowItemRenderer) ? 'cards' : 'songs'
      const last = out.shelves.at(-1)
      // A search gives each of its rows a shelf of its own.
      if (!title && last && !last.title && last.kind === kind) last.items.push(...items)
      else out.shelves.push({ title, kind, items })
    }
    const walk = o => {
      if (!o || typeof o !== 'object') return
      if (Array.isArray(o)) return o.forEach(walk)
      for (const [name, r] of Object.entries(o)) {
        if (SHELVES.includes(name)) {
          const all = r.contents || r.items || []
          add(text(first(r.header, 'title')) || text(r.title), all)
          const rest = r.continuations?.[0] || all.find(i => i.continuationItemRenderer)?.continuationItemRenderer.continuationEndpoint
          if (rest && name !== 'musicCarouselShelfRenderer') out.more = token(rest) || out.more
        } else if (name === 'musicCardShelfRenderer') {
          const goes = target(r.title?.runs?.[0]?.navigationEndpoint || r.onTap)
          const button = r.buttons?.map(b => b.buttonRenderer).find(b => target(b?.command || b?.navigationEndpoint)?.play)
          if (goes) out.top = { title: text(r.title), about: parts(r.subtitle).slice(0, round(r.thumbnail) ? 1 : 2).join(' • '), by: parts(r.subtitle)[1] || '', art: picture(r.thumbnail), round: round(r.thumbnail), ...goes, button: button ? { title: text(button.text), ...target(button.command || button.navigationEndpoint) } : null }
          add('', r.contents || [])
          // Under an artist their songs come without a name.
          if (out.top?.round) for (const i of out.shelves.at(-1)?.items || []) if (i.play && !i.about.includes(' • ')) { i.by = out.top.title; i.about = [i.about, i.by].filter(Boolean).join(' • ') }
        } else if (name === 'continuationItems') {
          add('', r)
          out.more = token(r.find(i => i.continuationItemRenderer)?.continuationItemRenderer.continuationEndpoint) || out.more
        } else if (name === 'chipCloudRenderer') {
          if (mixed) for (const { chipCloudChipRenderer: c } of r.chips || []) {
            const goes = target(c?.navigationEndpoint)
            if (goes?.page && text(c.text)) out.chips.push({ title: text(c.text), on: !!c.isSelected, ...goes })
          }
        } else if (/^music(ResponsiveHeader|Immersive|Visual|DetailHeader|Header|EditablePlaylist)\w*Renderer$/.test(name)) {
          out.title ||= text(first(r, 'title'))
          out.about ||= [...parts(r.subtitle).slice(0, 1), ...parts(r.secondSubtitle).slice(0, 1)].join(' • ')
          out.art ||= picture(r.thumbnail)
          out.by ||= text(r.straplineTextOne)
          const play = target(first(r, 'playNavigationEndpoint') || r.playButton?.buttonRenderer?.navigationEndpoint)
          if (play?.play) out.play ||= play.play
          const mix = first(r.menu, 'items')?.map(i => i.menuNavigationItemRenderer).find(i => i?.icon?.iconType === 'MUSIC_SHUFFLE') || first(r.buttons, 'items')?.map(i => i.menuNavigationItemRenderer).find(i => i?.icon?.iconType === 'MUSIC_SHUFFLE')
          const shuffle = target(mix?.navigationEndpoint) || (r.playButton?.buttonRenderer?.icon?.iconType === 'MUSIC_SHUFFLE' ? play : null)
          if (shuffle?.play) out.shuffle ||= shuffle.play
        } else if (!/^(frameworkUpdates|responseContext|microformat|background|overlay)$/.test(name)) {
          if (name === 'continuations' && r[0]?.nextContinuationData) out.more = token(r[0])
          walk(r)
        }
      }
    }
    walk(answer)
    // An album's songs have neither its cover nor its artist.
    if (out.play) for (const i of out.shelves[0]?.items || []) if (i.play && !i.art) { i.art = out.art; i.by ||= out.by }
    return out
  }
  return { of }
})()
