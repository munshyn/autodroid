package com.husny.autodroid

/** YouTube Music's page in the car: the same WebView as YouTube, with its own script and the lyrics panel over it. */
internal const val MUSIC_HOME = "https://music.youtube.com/"

internal fun isMusicUrl(url: String?) = url != null && Regex("^https://music\\.youtube\\.com(/|$)").containsMatchIn(url)

// A video page of YouTube itself: songs on YouTube Music have no video controls, gestures or countdown.
internal fun isWatchUrl(url: String) = videoIdFromUrl(url) != null && !isMusicUrl(url)

internal const val MUSIC_PREFIX = "music:"
internal fun musicUrl(id: String) = MUSIC_HOME + "watch?v=" + id
internal fun musicSearchUrl(query: String) = MUSIC_HOME + "search?q=" + java.net.URLEncoder.encode(query, "UTF-8")

// YouTube Music's own buttons: they follow its queue, which the player's nextVideo() doesn't know.
internal const val MUSIC_NEXT = "(b=>b&&(b.querySelector('button')||b).click())(document.querySelector('ytmusic-player-bar .next-button'))"
internal const val MUSIC_PREVIOUS = "(b=>b&&(b.querySelector('button')||b).click())(document.querySelector('ytmusic-player-bar .previous-button'))"

// Asks YouTube Music itself for a song's lyrics, as its own app does (the mobile answer has each line's time; the web
// one never does), and hands them to yta.words: no other service is involved.
private const val MUSIC_LYRICS =
    "(async id=>{const say=l=>yta.words(id,JSON.stringify(l));try{" +
        "const c=ytcfg.get('INNERTUBE_CONTEXT'),k=ytcfg.get('INNERTUBE_API_KEY');" +
        "const post=(ep,context,b)=>fetch('/youtubei/v1/'+ep+'?prettyPrint=false&key='+k,{method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify({context,...b})}).then(r=>r.json());" +
        "const t=JSON.stringify(await post('next',c,{videoId:id})).match(/MPLYt[\\w-]+/);if(!t)return say([]);" +
        "const m=await post('browse',{client:{...c.client,clientName:'ANDROID_MUSIC',clientVersion:'7.21.50'}},{browseId:t[0]});" +
        "const find=o=>{if(!o||typeof o!=='object')return null;if(Array.isArray(o.timedLyricsData))return o.timedLyricsData;" +
        "for(const v of Object.values(o)){const f=find(v);if(f)return f}return null};" +
        "const d=find(m);if(d)return say(d.map(l=>[l.cueRange?+l.cueRange.startTimeMilliseconds:-1,l.lyricLine||'']));" +
        "const w=(JSON.stringify(m).match(/\"description\":\\{\"runs\":\\[\\{\"text\":(\"(?:[^\"\\\\]|\\\\.)*\")/)||[])[1];" +
        "say(w?JSON.parse(w).split('\\n').map(x=>[-1,x]):[])}catch(e){say([])}})"

// Phone page: the phone never plays. A song that starts some other way (Play all) is paused and sent to the car (remote.cast).
internal const val MUSIC_PHONE_JS =
    "(()=>{if(window.__ytrm)return;window.__ytrm=1;let last='';" +
        "document.addEventListener('play',e=>e.target.pause&&e.target.pause(),true);" +
        // A tapped song goes straight to the car, without opening the page's own player.
        "document.addEventListener('click',e=>{const a=e.target.closest&&e.target.closest('a[href*=\"watch?v=\"]');" +
        "if(a&&remote.cast(a.href)){e.preventDefault();e.stopImmediatePropagation()}},true);" +
        "setInterval(()=>{document.querySelectorAll('video').forEach(v=>v.paused||v.pause());" +
        "const p=document.getElementById('movie_player'),d=p&&p.getVideoData&&p.getVideoData();" +
        "if(d&&d.video_id&&d.video_id!==last){last=d.video_id;remote.cast('https://music.youtube.com/watch?v='+last)}},300)})()"

// Injected on every music.youtube.com load (a SPA, like m.youtube.com):
// - fakes a visible page so music keeps playing behind Maps, if "background" is on
// - hides "Open app" and the sign-in links (sign-in happens on the phone)
// - reports play/pause, song, artist, cover and position every 500 ms; during an ad only that there is one
// ponytail: tied to YouTube Music's web markup; re-check via chrome://inspect when it changes
internal const val MUSIC_JS =
    "(()=>{if(window.__ytam)return;window.__ytam=1;" +
        "const P=Document.prototype,H=Object.getOwnPropertyDescriptor(P,'hidden').get,V=Object.getOwnPropertyDescriptor(P,'visibilityState').get;" +
        "Object.defineProperty(document,'hidden',{get(){return yta.flag('background')?false:H.call(this)}});" +
        "Object.defineProperty(document,'visibilityState',{get(){return yta.flag('background')?'visible':V.call(this)}});" +
        "window.addEventListener('visibilitychange',e=>{if(yta.flag('background'))e.stopImmediatePropagation()},true);" +
        "const s=document.createElement('style');s.textContent='a[href*=\"accounts.google.com\"],ytmusic-open-app-promo-renderer,ytmusic-mealbar-promo-renderer{display:none!important}';" +
        "document.head.appendChild(s);let pl=null;setInterval(()=>{" +
        "const p=document.getElementById('movie_player'),v=p&&p.querySelector('video'),on=!!v&&!v.paused&&!v.ended;" +
        "if(on!==pl){pl=on;yta.playing(on)}" +
        "const d=p&&p.getVideoData&&p.getVideoData();if(!d||!d.video_id||!d.title)return;" +
        "const ad=p.classList.contains('ad-showing')||p.classList.contains('ad-interrupting');" +
        "const i=document.querySelector('ytmusic-player-bar img.image'),art=i&&/^https:/.test(i.src)?i.src:'https://i.ytimg.com/vi/'+d.video_id+'/hqdefault.jpg';" +
        "if(!ad&&window.__ytamL!==d.video_id){window.__ytamL=d.video_id;" + MUSIC_LYRICS + "(d.video_id)}" +
        "yta.song(d.video_id,d.title,(d.author||'').replace(/ - Topic$/,''),art,Math.round(v?v.currentTime*1000:0),Math.round(v&&isFinite(v.duration)?v.duration*1000:0),ad)" +
        "},500)})()"
