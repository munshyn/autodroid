package dev.begati.youtubeauto

// m.youtube.com markup the injected scripts depend on. When YouTube changes its site, re-inspect the page via
// chrome://inspect and fix the selectors here first.
private const val PLAYER_ID = "movie_player"
private const val MAIN_VIDEO = "#movie_player video"
private const val PLAYER_CONTAINER = "#player-container-id"
private const val SKIP_AD_BUTTONS = ".ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern"
private const val PLAYLIST_PANEL = "ytm-playlist-engagement-panel"
// Promoted items in the feed and search, and the companion ad under the player (hidden under html.yta-noads).
// On the home grid an ad sits in a ytm-rich-item-renderer cell of its own: hide the cell, or it stays an empty tile.
private const val FEED_ADS = "html.yta-noads ad-slot-renderer,html.yta-noads ytm-promoted-sparkles-web-renderer," +
    "html.yta-noads ytm-rich-item-renderer:has(ad-slot-renderer,ytm-promoted-sparkles-web-renderer)," +
    "html.yta-noads ytm-companion-ad-renderer"
// YouTube's own navigation (top bar, bottom tab bar): the car's action strip replaces it. ytm-app keeps 48 px of
// padding for the top bar and the feed's chip bar is fixed under it, so both move up.
private const val YT_NAV = "ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer"
private const val YT_NAV_GAPS = "ytm-app{padding-top:0!important}ytm-feed-filter-chip-bar-renderer{top:0!important}"
// Google sign-in links ("Fazer login" rows and buttons, like buttons while signed out): sign-in happens on the phone.
// Feed and search titles cap their height in px for the default font size; the car's text zoom (130% by default) makes two lines
// taller than that and cuts the second one. The 2-line clamp still applies.
// History rows (compact items) and the library's video and playlist shelves (cards) cap titles and the channel + views
// block the same way.
private const val TITLE_FIT = ".ytLockupMetadataViewModelTitle,.ytLockupMetadataViewModelHeadingReset,.media-item-headline,.media-item-metadata," +
    ".YtmCompactMediaItemSubhead,.YtmCompactMediaItemMetadataContent,.YtmCompactMediaItemHost," +
    ".video-card-title,.video-card-subhead,.video-card-metadata,.playlist-card-title,.playlist-card-subhead,.playlist-card-metadata" +
    "{max-height:none!important;height:auto!important}"
// Feed: each item's ⋮ (40 px, beside the title; history rows too) catches arm's-length taps meant for the video, and
// its sheet is fiddly in a car, as is the chip bar's Explore drawer (compass); the filter chips (32 px) grow to 44 px
// within their 48 px bar. The compass was `.more-drawer`; since 2026-11 it is an icon-only chip, matched by that shape
// (not its label, which is translated).
private const val FEED_TOUCH = ".ytLockupMetadataViewModelMenuButton,.shortsLockupViewModelHostInlineMetadataMenu,ytm-menu-renderer," +
    ".YtmCompactMediaItemMenu,ytm-feed-filter-chip-bar-renderer .more-drawer," +
    "ytm-feed-filter-chip-bar-renderer ytm-chip-cloud-chip-renderer:has(.ytChipShapeOnlyIconPadding)" +
    "{display:none!important}ytm-feed-filter-chip-bar-renderer .chip-container" +
    "{height:44px!important;min-height:44px!important;padding:0 18px!important}" +
    // Since 2026-11 a chip is chip-shape > .ytChipShapeChip (32 px) in a renderer with 8 px above and below.
    "ytm-feed-filter-chip-bar-renderer ytm-chip-cloud-chip-renderer{padding-top:2px!important;padding-bottom:2px!important}" +
    "ytm-feed-filter-chip-bar-renderer .ytChipShapeChip{height:44px!important;min-height:44px!important;padding:0 18px!important}"
private const val SIGN_IN_LINKS = "a[href*=\"accounts.google.com\"],ytm-button-renderer:has(>a[href*=\"accounts.google.com\"])"

// Sets the saved quality on the current video.
internal const val JS_APPLY_QUALITY =
    "(p=>{if(p&&p.setPlaybackQualityRange){const q=yta.quality();p.setPlaybackQualityRange(q,q)}})" +
        "(document.getElementById('${PLAYER_ID}'))"

// Sets the saved speed and turns captions on/off on the current video. load/unloadModule is used because
// toggleSubtitlesOn proved unreliable on m.youtube.com (stale isSubtitlesOn, toggles ignored).
// ponytail: internal player API of m.youtube.com, re-check via chrome://inspect if speed or captions stop applying
internal const val JS_APPLY_PLAYBACK =
    "(p=>{if(!p||!p.setPlaybackRate)return;window.__ytaRAt=Date.now();p.setPlaybackRate(+yta.speed());" +
        "p[yta.flag('captions')?'loadModule':'unloadModule']('captions')})(document.getElementById('${PLAYER_ID}'))"

// Audio tracks of the current video (dubbed languages, issue #18), as the player names them: the one playing first,
// then the original, then the rest; null with fewer than two. YouTube's own track menu sits in the hidden top controls.
// The list the video plays in, as YouTube's playlist panel holds it (spec playlist-view): id, title and videos, for
// parsePlaylistPanel; null without a list. The panel's data follows the list as it moves on (ytInitialData does not).
internal const val JS_PLAYLIST =
    "(d=>d&&d.contents?{playlistId:d.playlistId,title:d.title,contents:d.contents}:null)" +
        "(document.querySelector('ytm-playlist-engagement-panel')?.data)"
internal const val JS_AUDIO_TRACKS =
    "(p=>{const a=p&&p.getAvailableAudioTracks?p.getAvailableAudioTracks():[];if(a.length<2)return null;" +
        "const c=String(p.getAudioTrack()),k=t=>String(t)===c?0:Object.values(t).some(v=>v&&v.isDefault===true)?1:2;" +
        "return a.slice().sort((x,y)=>k(x)-k(y)).map(String)})(document.getElementById('${PLAYER_ID}'))"
// Switches the current video to the audio track named [name] (from JS_AUDIO_TRACKS).
internal fun jsSetAudioTrack(name: String) =
    "(p=>{const t=p.getAvailableAudioTracks().find(t=>String(t)===${org.json.JSONObject.quote(name)});t&&p.setAudioTrack(t)})" +
        "(document.getElementById('${PLAYER_ID}'))"

// Injected on every full page load (m.youtube.com is a SPA, so the guard keeps it to once per window):
// - fakes a visible page so YouTube keeps playing while the car shows another app (Maps etc.), if "background" is on
// - reports play/pause of the main player (not feed previews) and the video's title/channel/thumbnail to the app through the `yta` bridge
//   (from the page's navigator.mediaSession, falling back to document.title, the player's author and the ytimg thumbnail)
// - hides the playlist "Próximo / Mix de ..." bar that covers the player on short car screens
// - hides promoted items in the feed and search (FEED_ADS), if "skipAds" is on
// - hides YouTube's top bar and tab bar (YT_NAV) and its sign-in links (SIGN_IN_LINKS)
// - stretches the player over the whole screen on /watch pages (polled, SPA navigation has no load event), if "fullscreen" is on,
//   with the video's object-fit from yta.aspect() (Ajustar/Preencher/Esticar)
// - runs ads to their end and clicks "Pular anúncio", if "skipAds" is on (ads that got past assets/page_start.js)
// - keeps captions unloaded whenever YouTube turns them on by itself, while "captions" is off
// Flags are read through the bridge on every use, so settings changes apply without a reload.
// - starts each video at the saved default quality (360p unless changed); applied once per video id, and ads
//   have their own id so they don't eat it. A quality picked later in the player menu becomes the new default.
// - same per-video moment: applies the saved speed (a speed picked in the player becomes the default too)
//   and captions on/off
// - reports the watch position every 500 ms so a rebuilt car screen resumes where it was
// - opens /shorts/<id> as /watch?v=<id> (the shorts page blocks playback behind an "open the app" dialog)
// - unmutes a video that autoplayed muted (opened from the phone or the media card), during its first 5 s
// ponytail: tied to m.youtube.com markup; re-inspect via chrome://inspect when YouTube changes it
internal const val PAGE_JS =
    "(()=>{if(window.__yta)return;window.__yta=1;" +
        "const P=Document.prototype,H=Object.getOwnPropertyDescriptor(P,'hidden').get," +
        "V=Object.getOwnPropertyDescriptor(P,'visibilityState').get;" +
        "Object.defineProperty(document,'hidden',{get(){return yta.flag('background')?false:H.call(this)}});" +
        "Object.defineProperty(document,'visibilityState',{get(){return yta.flag('background')?'visible':V.call(this)}});" +
        "window.addEventListener('visibilitychange',e=>{if(yta.flag('background'))e.stopImmediatePropagation()},true);" +
        "const meta=()=>{const m=navigator.mediaSession&&navigator.mediaSession.metadata;" +
        "const id=new URLSearchParams(location.search).get('v');" +
        "const pv=document.getElementById('${PLAYER_ID}'),vd=pv&&pv.getVideoData&&pv.getVideoData();" +
        // document.title is a bare "YouTube" until the page fills it in: skip that placeholder.
        "const tt=m&&m.title||document.title.replace(/ - YouTube\$/,'');if(tt==='YouTube')return;" +
        "yta.meta(tt,m&&m.artist||vd&&vd.author||''," +
        "m&&m.artwork&&m.artwork.length?m.artwork[m.artwork.length-1].src:(id?'https://i.ytimg.com/vi/'+id+'/hqdefault.jpg':''))};" +
        // Only the main player (watch page or miniplayer) counts: a feed preview playing is not "a video playing".
        "const main=e=>e.target.closest&&!!e.target.closest('#${PLAYER_ID}');" +
        "document.addEventListener('play',e=>{if(!main(e))return;yta.playing(true);meta();setTimeout(meta,1500)},true);" +
        "document.addEventListener('pause',e=>main(e)&&yta.playing(false),true);" +
        // A tap on a quality item of YouTube's menu (button[role=menuitem] whose text starts with "1440p" and the like;
        // the row that opens the list reads "Qualidade1440p" and is not a pick).
        "document.addEventListener('click',e=>{const m=e.target.closest&&e.target.closest('[role=menuitem]');" +
        "if(m&&/^\\s*\\d{3,4}p/.test(m.textContent))window.__ytaPickAt=Date.now()},true);" +
        "let qId='';document.addEventListener('play',()=>{const p=document.getElementById('${PLAYER_ID}');" +
        "const id=p&&p.getVideoData&&p.getVideoData().video_id;" +
        "if(!id||id===qId||!p.setPlaybackQualityRange)return;qId=id;" + JS_APPLY_QUALITY + ";" + JS_APPLY_PLAYBACK + ";" +
        // Only a change within 3 s of a tap on YouTube's quality menu is the user's pick: YouTube also switches on its
        // own (steps 4K up, drops on a slow decoder, falls back on a video lacking the saved quality) (spec quality-pick).
        "if(!p.__yta){p.__yta=1;p.addEventListener('onPlaybackQualityChange'," +
        "v=>{if(Date.now()-(window.__ytaPickAt||0)<3000&&yta.quality()!=='auto')yta.saveQuality(v)});" +
        // Same for speed; the id check also skips YouTube resetting the rate as the next video loads.
        "p.addEventListener('onPlaybackRateChange',r=>{if(Date.now()-window.__ytaRAt>2000&&" +
        "p.getVideoData().video_id===qId)yta.saveSpeed(String(r))})}},true);" +
        "const s=document.createElement('style');" +
        "s.textContent='${PLAYLIST_PANEL}{display:none!important}" +
        "${FEED_ADS}{display:none!important}" +
        "${YT_NAV},${SIGN_IN_LINKS}{display:none!important}${YT_NAV_GAPS}${TITLE_FIT}${FEED_TOUCH}" +
        // Fullscreen video: the host's strips sit over the player's top corner and already have play/pause, the media
        // bar and the steering wheel have previous and next, and the car settings have captions and quality. YouTube's
        // top controls and middle buttons would only repeat them, so they hide in every player state (spec
        // player-controls); the progress bar and time stay for the tap-to-seek.
        "html.yta-watch player-top-controls{display:none!important}" +
        "html.yta-watch player-middle-controls,html.yta-watch player-middle-controls *{visibility:hidden!important}" +
        // YouTube's fullscreen button: the car video already fills the screen and the aspect is the host's button.
        "html.yta-watch .ytwPlayerBottomControlsFullscreenButtonWrapper,html.yta-watch .ytwPlayerBottomControlsFullscreenButtonWrapper *" +
        "{visibility:hidden!important}" +
        "html.yta-watch ${PLAYER_CONTAINER}{position:fixed!important;inset:0!important;" +
        "width:100vw!important;height:100vh!important;z-index:99999!important;background:#000!important}" +
        // Wrappers between the container and the video (#player keeps an aspect-ratio padding, the video
        // container has height 0): without this the video gets 100% of 0 px and the screen stays black.
        "html.yta-watch ${PLAYER_CONTAINER} #player,html.yta-watch ${PLAYER_CONTAINER} .html5-video-container" +
        "{position:absolute!important;inset:0!important;width:100%!important;height:100%!important;padding:0!important}" +
        "html.yta-watch ${PLAYER_CONTAINER} .html5-video-player,html.yta-watch ${PLAYER_CONTAINER} video" +
        "{width:100%!important;height:100%!important;left:0!important;top:0!important;object-fit:var(--yta-fit,contain)!important}" +
        // Values match YouTube's own control text (time row 12 px, chapter 14 px, weight 500, before the car's text zoom).
        ".yta-title{display:none}" +
        "html.yta-watch .yta-title:not([hidden]){display:block;position:absolute;left:0;right:10px;bottom:100%;" +
        "pointer-events:none;font-family:Roboto,Arial,sans-serif;color:#fff;text-shadow:0 1px 3px rgba(0,0,0,.85);visibility:hidden}" +
        // On screen exactly while the car's strips are (spec title-with-strips): the app sets yta-strips, and the block
        // overrides the visibility YouTube hides its controls with, also when they hide before the strips.
        "html.yta-watch.yta-strips .yta-title{visibility:visible}" +
        // YouTube's progress bar and time row follow the same strips (spec newtube-picks, P4): shown with them, also
        // after YouTube hides its controls, and hidden without them, also while YouTube shows its controls.
        "html.yta-watch.yta-strips ${PLAYER_CONTAINER} .ytPlayerProgressBarHost," +
        "html.yta-watch.yta-strips ${PLAYER_CONTAINER} player-time-display{visibility:visible!important}" +
        "html.yta-watch:not(.yta-strips) ${PLAYER_CONTAINER} .ytPlayerProgressBarHost," +
        "html.yta-watch:not(.yta-strips) ${PLAYER_CONTAINER} player-time-display{visibility:hidden!important}" +
        ".yta-title>div{overflow:hidden;white-space:nowrap;text-overflow:ellipsis;text-align:left}" +
        ".yta-title>div:first-child{font-size:14px;font-weight:500;line-height:1.3}" +
        ".yta-title>div:last-child{font-size:12px;font-weight:400;line-height:1.3;opacity:.8}';" +
        "document.head.appendChild(s);" +
        "let umId='',umN=0,pl=null;setInterval(()=>{" +
        // Shorts pages on m.youtube.com block playback behind an "Assistir no app YouTube" dialog; the watch page of
        // the same id plays normally, so open that instead (as videos sent from the phone do).
        "const sh=location.pathname.match(/^\\/shorts\\/([\\w-]{11})/);if(sh){location.replace('/watch?v='+sh[1]);return}" +
        // Play/pause and metadata also by polling: a video that starts before this script is injected (loadUrl from
        // the phone or the media card) fires its play event too early to be heard.
        // pl starts unknown so a new document (Início after a video) reports its state even when nothing plays.
        "const v=document.querySelector('${MAIN_VIDEO}'),on=!!v&&!v.paused&&!v.ended;if(on!==pl){pl=on;yta.playing(on)}" +
        // Title and channel fill in late after a load (document.title is "YouTube" at first): report while playing;
        // the app drops repeats.
        "if(on&&location.pathname==='/watch')meta();" +
        "document.documentElement.classList.toggle('yta-watch'," +
        "yta.flag('fullscreen')&&location.pathname==='/watch');" +
        "document.documentElement.style.setProperty('--yta-fit',yta.aspect());" +
        "document.documentElement.classList.toggle('yta-noads',yta.flag('skipAds'));" +
        // Only the URL's own video counts: during an ad the player reports the ad's id and time.
        "const p=document.getElementById('${PLAYER_ID}'),id=new URLSearchParams(location.search).get('v');" +
        // End of the video (spec video-end), with the last autoplay state YouTube's toggle showed: the toggle is only in
        // the page on some videos, so -1 when it was never seen. Reported while ended and once when that changes.
        // The phone's autoplay setting wins (spec autoplay-setting): a switch showing the other state is flipped.
        "const at=document.querySelector('.ytwAutonavToggleButtonHost');if(at){window.__ytaAn=at.getAttribute('aria-pressed')==='true';" +
        "if(window.__ytaAn!==yta.flag('autoplay')){at.click();window.__ytaAn=!window.__ytaAn}}" +
        "const en=!!p&&!!p.getPlayerState&&p.getPlayerState()===0&&location.pathname==='/watch';" +
        "if(en||en!==window.__ytaEn){window.__ytaEn=en;yta.ended(en,window.__ytaAn===undefined?-1:window.__ytaAn?1:0,p&&p.getVideoData?p.getVideoData().video_id||'':'')}" +
        // Previous and next of YouTube's player (spec prev-next): its own buttons stay in the page while hidden, the
        // first one previous and the second next; enabled means there is a video to go to. Reported when that changes.
        "const nb=[...document.querySelectorAll('.player-middle-controls-prev-next-button')].map(b=>!b.classList.contains('icon-disable'));" +
        "const nk=id+','+(nb[0]===true)+','+(nb[1]===true);if(nk!==window.__ytaNb){window.__ytaNb=nk;yta.neighbors(nb[0]===true,nb[1]===true)}" +
        // Ads: unskippable ones have no button, and YouTube may ignore a scripted click, so the ad is also run to
        // its end (the player then moves on to the video by itself).
        "const ad=!!p&&p.classList.contains('ad-showing');" +
        // Title and channel above YouTube's time row (spec video-title), shown with the car's strips (yta-strips).
        // Only the URL's own video counts, so an ad shows nothing. Re-added when YouTube redraws.
        "const cb=document.querySelector('.player-controls-bottom-left');if(cb){let tb=cb.querySelector('.yta-title');" +
        "if(!tb){tb=document.createElement('div');tb.className='yta-title';" +
        "for(let i=0;i<2;i++){const l=document.createElement('div');l.dir='auto';tb.appendChild(l)}cb.appendChild(tb)}" +
        "const td=!ad&&p&&p.getVideoData&&p.getVideoData(),tk=!!td&&td.video_id===id&&!!td.title;" +
        "tb.hidden=!tk;if(tk){tb.children[0].textContent=td.title;tb.children[1].textContent=td.author||'';" +
        // Short titles read bigger: from 20 px down to 14 px, 1 px at a time, until the line fits; then the ellipsis.
        "const t0=tb.children[0],fk=td.title+'|'+cb.clientWidth+'|'+getComputedStyle(cb).fontSize;if(t0.__k!==fk){t0.__k=fk;let fs=20;t0.style.fontSize=fs+'px';" +
        "while(fs>14&&t0.scrollWidth>t0.clientWidth)t0.style.fontSize=--fs+'px'}}}" +
        "if(ad&&yta.flag('skipAds')){" +
        "if(v&&v.duration>0&&isFinite(v.duration)&&v.currentTime<v.duration-0.1)v.currentTime=v.duration;" +
        "document.querySelector('${SKIP_AD_BUTTONS}')?.click()}" +
        // YouTube turns (auto-generated) captions on by itself after our per-video apply: around ads, as a muted
        // autoplay is unmuted and, on a fresh install, after a seek (a SponsorBlock skip). While captions are off in
        // the settings they are unloaded whenever they show up, the player's own CC button included.
        "if(p&&p.getOption&&!ad&&!yta.flag('captions')){" +
        "const t=p.getOption('captions','track');if(t&&t.languageCode)p.unloadModule('captions')}" +
        // A video opened without a tap on the car (phone remote, media card) autoplays muted, and the player mutes it
        // again right after the play event; unmute during its first 5 s of playback, so a later mute by hand sticks.
        "if(id&&p&&p.isMuted&&p.getPlayerState()===1&&p.getVideoData().video_id===id){if(id!==umId){umId=id;umN=0}if(umN++<10&&p.isMuted())p.unMute()}" +
        "if(id&&p&&p.getVideoData&&p.getVideoData().video_id===id)yta.time(id,Math.floor(p.getCurrentTime()),Math.floor(p.getDuration()||0),p.getPlaybackRate?p.getPlaybackRate():1)},500)})()"

// Phone page (once per document): the phone is a remote, so it never plays.
// - a tap on a video link (capture phase, before YouTube's own handlers) goes to remote.cast and is cancelled
//   when the link has a video id; links without one are left alone
// - landing on /watch or /shorts some other way (autoplay, SPA navigation) goes back and casts that page
// - every <video> that starts playing (feed previews included) is paused
// ponytail: tied to m.youtube.com markup and routing; re-check via chrome://inspect if videos start playing on the phone
internal const val PHONE_JS =
    "(()=>{if(window.__ytr)return;window.__ytr=1;" +
        "const abs=h=>new URL(h,location.href).href;" +
        "document.addEventListener('click',e=>{const a=e.target.closest&&e.target.closest('a[href]');" +
        "if(a&&remote.cast(abs(a.getAttribute('href')))){e.preventDefault();e.stopImmediatePropagation()}},true);" +
        "document.addEventListener('play',e=>e.target.pause&&e.target.pause(),true);" +
        "let last='';setInterval(()=>{document.querySelectorAll('video').forEach(v=>v.paused||v.pause());" +
        "if(!/^\\/(watch|shorts\\/)/.test(location.pathname))last='';" +
        "else if(location.href!==last){last=location.href;if(remote.cast(last))history.back()}},300)})()"

// Controls act on the main player (watch page or miniplayer), the same video whose state yta.playing reports.
internal const val JS_PLAY = "document.querySelector('${MAIN_VIDEO}')?.play()"
internal const val JS_PAUSE = "document.querySelector('${MAIN_VIDEO}')?.pause()"
internal const val JS_TOGGLE = "(v=>v&&(v.paused?v.play():v.pause()))(document.querySelector('${MAIN_VIDEO}'))"
internal const val JS_RESTART = "(v=>v&&(v.currentTime=0))(document.querySelector('${MAIN_VIDEO}'))"
// Moves the main video [seconds] back (negative) or forward, within the video.
internal fun jsSeekBy(seconds: Int) =
    "(v=>v&&(v.currentTime=Math.max(0,Math.min(v.duration||1e9,v.currentTime+($seconds)))))(document.querySelector('${MAIN_VIDEO}'))"
// Puts the main video at [seconds].
internal fun jsSeekTo(seconds: Double) = "(v=>v&&(v.currentTime=$seconds))(document.querySelector('${MAIN_VIDEO}'))"
// Player's own "previous" and "next": the playlist's item, or the autoplay pick outside a playlist. In a mix
// (list=RD...) the player has no playlist and nextVideo() leaves it, so in a playlist "next" clicks the page's own
// next button (the last of the prev/next pair), which follows the list.
internal const val JS_PREVIOUS = "document.getElementById('${PLAYER_ID}')?.previousVideo?.()"
internal const val JS_NEXT =
    "(b=>location.search.includes('list=')&&b&&!b.classList.contains('icon-disable')?b.click()" +
        ":document.getElementById('${PLAYER_ID}')?.nextVideo?.())" +
        "([...document.querySelectorAll('.player-middle-controls-prev-next-button')].pop())"
// Player and progress bar rects in page px (the bar only while YouTube's controls show it), and the main video's time.
private const val PROGRESS_BAR = ".ytPlayerProgressBarDragContainer"
internal const val JS_GEOMETRY =
    "(()=>{const r=e=>{if(!e)return null;const b=e.getBoundingClientRect();return[b.left,b.top,b.right,b.bottom]};" +
        "const v=document.querySelector('${MAIN_VIDEO}'),b=document.querySelector('${PROGRESS_BAR}');" +
        "return{p:r(document.getElementById('${PLAYER_ID}')),b:b&&getComputedStyle(b).visibility==='visible'?r(b):null," +
        "d:v&&isFinite(v.duration)?v.duration:0,t:v?v.currentTime:0}})()"

// Home's rows for the fling's snap (see rowSnap), page px: path, scroll position, its bottom, each row's top and height
// (grid items and sections such as the Shorts shelf; a hidden ad cell has height 0).
internal const val JS_ROWS =
    "(()=>{const s=document.scrollingElement;return{p:location.pathname,y:scrollY,m:s.scrollHeight-innerHeight," +
        "r:[...document.querySelectorAll('ytm-rich-item-renderer,ytm-rich-section-renderer')]" +
        ".map(e=>{const b=e.getBoundingClientRect();return[Math.round(b.top+scrollY),Math.round(b.height)]})}})()"

/**
 * The phone app's download button on each video card (spec phone-download-button), labelled [download] and, once the
 * video is in Downloads, [done]. Every second it finds each card's ⋮ (Home and playlists, search, channel), keeps the
 * cards whose thumbnail badge reads a duration (Shorts have none; a live or a premiere shows "AO VIVO" or "Em breve"
 * there) and are no ad, puts the button before the ⋮ and shows ✓ for the ids `remote.downloaded()` lists. A tap stops there: the card's
 * link does not run, so nothing opens or goes to the car; `remote.download` queues it or says it is already there.
 */
internal fun phoneDownloadJs(download: String, done: String) =
    "(()=>{if(window.__ytdl)return;window.__ytdl=1;" +
        "const L=${org.json.JSONObject.quote(download)},D=${org.json.JSONObject.quote(done)};" +
        "const P='M480,640L280,440l56,-58 104,104v-326h80v326l104,-104 56,58 -200,200ZM240,800q-33,0 -56.5,-23.5T160,720v-120h80v120h480v-120h80v120q0,33 -23.5,56.5T720,800L240,800Z'," +
        "C='M382,720L154,492l57,-57 171,171 367,-367 57,57 -424,424Z';" +
        // The page enforces Trusted Types: no innerHTML, the icon is built node by node.
        "const N='http://www.w3.org/2000/svg',svg=d=>{const s=document.createElementNS(N,'svg'),p=document.createElementNS(N,'path');" +
        "s.setAttribute('viewBox','0 0 960 960');s.setAttribute('width','24');s.setAttribute('height','24');s.setAttribute('fill','currentColor');" +
        "p.setAttribute('d',d);s.appendChild(p);return s};" +
        "const set=(b,on)=>{if(b.dataset.on===String(on))return;b.dataset.on=on;b.replaceChildren(svg(on?C:P));b.setAttribute('aria-label',on?D:L)};" +
        "const stop=e=>{e.stopPropagation();e.stopImmediatePropagation()};" +
        "const scan=()=>{const ids=new Set(remote.downloaded().split(','));" +
        "document.querySelectorAll('.ytLockupMetadataViewModelMenuButton,.media-item-menu,.YtmCompactMediaItemMenu').forEach(m=>{" +
        "const c=m.closest('yt-lockup-view-model,ytm-media-item,ytm-compact-video-renderer');if(!c||c.closest('ad-slot-renderer'))return;" +
        "const a=c.querySelector('a[href*=\"/watch?v=\"]'),id=a&&(a.getAttribute('href').match(/[?&]v=([\\w-]{11})/)||[])[1];" +
        "const timed=[...c.querySelectorAll('badge-shape')].some(s=>/^\\d+(:\\d\\d)+\$/.test(s.textContent.trim()));" +
        "let b=m.previousElementSibling;if(!(b&&b.classList.contains('yta-dl'))){if(!id||!timed)return;" +
        "b=document.createElement('button');b.className='yta-dl';" +
        "b.style.cssText='flex:none;width:48px;height:48px;padding:12px;margin:0;border:0;background:none;display:flex;align-items:center;justify-content:center';" +
        "b.addEventListener('click',e=>{e.preventDefault();stop(e);if(remote.download(b.dataset.url))set(b,true)},true);m.before(b);" +
        // Home's ⋮ floats in the corner (absolute): the button floats beside it, centred on it, and the title makes room once
        // (marked: a button removed and made again on a recycled card must not widen it again).
        "const s=getComputedStyle(m);if(s.position==='absolute'){const t=m.previousElementSibling&&m.previousElementSibling.previousElementSibling;" +
        "Object.assign(b.style,{position:'absolute',top:(parseFloat(s.top)||0)+(m.offsetHeight-48)/2+'px',right:(parseFloat(s.right)||0)+m.offsetWidth+'px'});" +
        "if(t&&!t.dataset.ytaPad){t.dataset.ytaPad=1;t.style.paddingRight=(parseFloat(getComputedStyle(t).paddingRight)||0)+48+'px'}}}" +
        "if(!id||!timed){b.remove();return}" +
        "b.dataset.url=a.getAttribute('href');b.style.color=getComputedStyle(m.querySelector('button')||m).color;set(b,ids.has(id))})};" +
        "scan();setInterval(scan,1000)})()"
