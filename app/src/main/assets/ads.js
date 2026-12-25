// Takes the ads out of what YouTube's server answers, before the player reads it. Runs first in every document of
// YouTube and YouTube Music. The names are those of the player's answers; look there again if ads come back.
(() => {
  if (window.__noAds) return
  window.__noAds = true
  const ADS = ['adPlacements', 'adSlots', 'playerAds', 'adBreakHeartbeatParams']
  const wanted = () => { try { return droid.on('skipAds') } catch { return true } }
  const empty = answer => {
    if (!answer || typeof answer !== 'object') return
    const found = ADS.filter(name => name in answer)
    if (found.length && wanted()) found.forEach(name => delete answer[name])
  }
  // The player's answer comes alone, as `playerResponse` of a larger one, or in a list of those.
  const clean = data => {
    for (const part of Array.isArray(data) ? data : [data]) {
      if (part && typeof part === 'object') { if (part === data) empty(part); empty(part.playerResponse) }
    }
    return data
  }
  const { parse } = JSON, { json } = Response.prototype
  JSON.parse = function (...args) { return clean(parse.apply(this, args)) }
  Response.prototype.json = function () { return json.call(this).then(clean) }
  // The first one is a variable in the page itself.
  let first
  Object.defineProperty(window, 'ytInitialPlayerResponse', { configurable: true, get: () => first, set: data => { first = clean(data) } })
})()
