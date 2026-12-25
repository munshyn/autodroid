package com.husny.autodroid

/**
 * The servers that advertising on ordinary websites comes from: what a page asks of them it doesn't get. Not in here are those that a site's
 * player needs as well, such as imasdk.googleapis.com and dai.google.com, without which some broadcasters show no film at all.
 */
internal object AdHosts {
    private val HOSTS = """
        doubleclick.net googlesyndication.com googleadservices.com adservice.google.com 2mdn.net googletagservices.com adtrafficquality.google
        amazon-adsystem.com adnxs.com adnxs-simple.com adsrvr.org rubiconproject.com pubmatic.com openx.net openx.com criteo.com criteo.net casalemedia.com
        indexww.com smartadserver.com sascdn.com adform.net adformdsp.net bidswitch.net 3lift.com sharethrough.com media.net contextweb.com yieldmo.com
        taboola.com taboolasyndication.com outbrain.com outbrainimg.com mgid.com revcontent.com zergnet.com dianomi.com nativo.com teads.tv
        adroll.com advertising.com adtechus.com yieldlab.net yieldlove.com improvedigital.com 360yield.com gumgum.com sonobi.com sovrn.com lijit.com
        triplelift.com undertone.com unrulymedia.com spotxchange.com spotx.tv springserve.com tremorhub.com freewheel.tv innovid.com serving-sys.com
        flashtalking.com adsafeprotected.com moatads.com doubleverify.com adcolony.com applovin.com unityads.unity3d.com vungle.com inmobi.com
        mopub.com smaato.net startappservice.com chartboost.com liftoff.io adkernel.com admixer.net adman.gr adition.com emxdgt.com rhythmone.com
        1rx.io onetag-sys.com richaudience.com seedtag.com smilewanted.com vidoomy.com connatix.com primis.tech aniview.com vidazoo.com
        insticator.com ezoic.net ezodn.com mediavine.com adthrive.com raptive.com setupad.net snigelweb.com publift.com adpushup.com playwire.com
        popads.net popcash.net propellerads.com propeller-tracking.com adsterra.com adsterratech.com exoclick.com exosrv.com exdynsrv.com
        juicyads.com trafficjunky.net trafficstars.com tsyndicate.com clickadu.com hilltopads.net hilltopads.com admaven.com ad-maven.com
        onclickads.net onclicka.com monetag.com highperformanceformat.com profitabledisplaynetwork.com effectivegatecpm.com realsrv.com
        a-ads.com coinzilla.com bidvertiser.com infolinks.com adcash.com yllix.com ero-advertising.com plugrush.com adspyglass.com zedo.com
        innity.net innity.com innity-asia.com admixer.com adstir.com ad-stir.com i-mobile.co.jp microad.jp genieesspv.jp fluct.jp ad-generation.jp
        crwdcntrl.net bluekai.com demdex.net everesttech.net exelator.com eyeota.net rlcdn.com tapad.com agkn.com mathtag.com turn.com
        scorecardresearch.com quantserve.com id5-sync.com liadm.com permutive.com adsymptotic.com ads-twitter.com ads.linkedin.com ads.yahoo.com
    """.trim().split(Regex("\\s+")).toHashSet()

    /** [host] or what it belongs to is one of them. */
    fun has(host: String?): Boolean {
        var name = host.orEmpty().lowercase()
        while ('.' in name) {
            if (name in HOSTS) return true
            name = name.substringAfter('.')
        }
        return false
    }
}
