package com.elad.faceblur.models

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.StatFs
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException

/** The user's model choices that persist: the network rule, the first-launch sheet seen, notifications asked. */
class ModelPrefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("models", Context.MODE_PRIVATE)

    var rule by mutableStateOf(
        NetworkRule(
            wifiOnly = sp.getBoolean("wifi_only", false),
            askOverMb = sp.getInt("ask_over_mb", NetworkRule.DEFAULT_MB),
        ),
    )
        private set

    /** Group the faces of one person as part of face detection (Settings, Models): on unless it was turned off. */
    var identityWanted by mutableStateOf(sp.getString("identity", null) != "off")
        private set

    fun chooseIdentity(on: Boolean) {
        identityWanted = on
        sp.edit().putString("identity", if (on) "on" else "off").apply()
    }

    /** The first-launch sheet ("ONIT's models") was shown and closed. */
    var introSeen by mutableStateOf(sp.getBoolean("intro_seen", false))
        private set

    /** Notifications were asked for once (for the download progress); never asked again. */
    val notificationsAsked: Boolean get() = sp.getBoolean("notifications_asked", false)

    fun updateRule(r: NetworkRule) {
        rule = r
        sp.edit().putBoolean("wifi_only", r.wifiOnly).putInt("ask_over_mb", r.askOverMb).apply()
    }

    fun markIntroSeen() {
        introSeen = true
        sp.edit().putBoolean("intro_seen", true).apply()
    }

    /** The speech model the user chose last ("HEBREW" or "MULTILINGUAL"; null: never chose). Compose state: the panel follows it. */
    var speechChoice by mutableStateOf(sp.getString("speech_choice", null))
        private set

    fun chooseSpeech(v: String?) {
        speechChoice = v
        sp.edit().apply { if (v == null) remove("speech_choice") else putString("speech_choice", v) }.apply()
    }

    /** The tier the user picked for [m] in the subtitle panel (null: never picked, so the default rule decides: see [com.elad.faceblur.subs.TierDefault]). */
    fun speechTier(m: com.elad.faceblur.subs.SpeechModel): com.elad.faceblur.subs.SpeechTier? =
        runCatching { sp.getString("speech_tier_" + m.name, null)?.let { com.elad.faceblur.subs.SpeechTier.valueOf(it) } }.getOrNull()

    fun chooseTier(m: com.elad.faceblur.subs.SpeechModel, t: com.elad.faceblur.subs.SpeechTier) {
        sp.edit().putString("speech_tier_" + m.name, t.name).apply()
    }

    /** "Not now" on the faster model's offer hides it until this time (ms since 1970; 0: never said). */
    var fasterOfferUntil by mutableStateOf(sp.getLong("faster_offer_until", 0L))
        private set

    fun snoozeFasterOfferUntil(t: Long) {
        fasterOfferUntil = t
        sp.edit().apply { if (t == 0L) remove("faster_offer_until") else putLong("faster_offer_until", t) }.apply()
    }

    /** An earlier build kept the wish here; it is in memory now. */
    fun clearOldWish() { sp.edit().remove("hebrew_wish").apply() }

    /** "Not now" on the Hebrew model's offer hides it until this time (ms since 1970; 0: never said). */
    var hebrewOfferUntil by mutableStateOf(sp.getLong("hebrew_offer_until", 0L))
        private set

    fun snoozeHebrewOfferUntil(t: Long) {
        hebrewOfferUntil = t
        sp.edit().apply { if (t == 0L) remove("hebrew_offer_until") else putLong("hebrew_offer_until", t) }.apply()
    }

    fun markNotificationsAsked() {
        sp.edit().putBoolean("notifications_asked", true).apply()
    }
}

/**
 * "Download on mobile data?": the packs a tap asked for and their size.
 * @param without asked before a batch or a template starts to translate: what goes on without the pack.
 */
class MeteredQuestion(val packs: List<PackId>, val bytes: Long, val without: Without? = null) {
    /** What "without translation" is said of: a batch's videos, or the one a template is applied to. */
    enum class Without { VIDEOS, VIDEO }

    /** The user's answer ("Download now": true); null while open, and when it closed without one. */
    var downloadNow: Boolean? = null
        internal set
}

/**
 * The downloads of model packs: one at a time, in the order asked, each started only when the
 * network rule allows ([NetworkPolicy], [DownloadQueue]): waiting ones start when the network
 * changes. Nothing downloads without a tap. While one runs, [ModelDownloadService] keeps the app
 * alive and shows the progress in a notification.
 */
class ModelDownloads private constructor(context: Context) {
    private val app = context.applicationContext
    val store = ModelStore.get(app)
    val prefs = ModelPrefs(app)

    /**
     * The card's "Use the Hebrew model" wish (see [com.elad.faceblur.subs.HebrewOffer.Wish]), in memory: it lives as long as the queue and the question it
     * belongs to (a process that dies loses all three), so a stale wish never switches the model on a later install from Settings.
     * Compose state, so the card follows a wish started or ended from another screen (a download queued in Settings).
     */
    private var hebrewWish by androidx.compose.runtime.mutableStateOf(false)

    /** In memory: counts the installs that fulfilled a wish; the subtitles panel switches to the Hebrew model (for this visit only) when it changes. */
    var hebrewSwitch by androidx.compose.runtime.mutableIntStateOf(0)
        private set

    /** Whether the wish is on (the card shows its progress only then). */
    val hebrewWishOn: Boolean get() = hebrewWish

    @Synchronized
    private fun applyWish(f: (com.elad.faceblur.subs.HebrewOffer.Wish) -> com.elad.faceblur.subs.HebrewOffer.Wish) {
        val before = com.elad.faceblur.subs.HebrewOffer.Wish(hebrewWish, prefs.speechChoice)
        val after = f(before)
        hebrewWish = after.wish
        if (after.choice != before.choice) prefs.chooseSpeech(after.choice)
    }

    /** "Use the Hebrew model" was tapped (the card, or its Try again). */
    fun startHebrewWish() = applyWish { it.start() }

    /** The download ended without the model (cancelled, failed, the question dismissed or replaced, the consent declined). */
    fun endHebrewWish() = applyWish { it.ended() }

    /** A Hebrew pack is installed: if the wish is on, the model becomes the choice and [hebrewSwitch] counts it (one step, so the wish is read and ended together). */
    @Synchronized
    fun hebrewInstalled() {
        val was = hebrewWish
        applyWish { it.installed() }
        if (was) hebrewSwitch++
    }
    init { prefs.clearOldWish() }
    @androidx.annotation.VisibleForTesting
    internal var downloader = Downloader()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val queue = DownloadQueue()
    private var activeJob: kotlinx.coroutines.Job? = null

    /** The network now (for the screens: "No internet connection"). */
    var net by mutableStateOf(Net.NONE)
        private set

    /** A question for the screen to ask ("Download on mobile data?"), or null. */
    var question by mutableStateOf<MeteredQuestion?>(null)
        private set

    /**
     * Packs a tap asked for whose licence terms aren't accepted yet: the screen shows the consent
     * ([LicenceConsentHost]) and answers with [acceptConsent] or [declineConsent]. Nothing of the
     * tap is queued before that.
     */
    var consentAsk by mutableStateOf<ConsentAsk?>(null)
        private set

    /** The last pack that became ready (the screen says so once), or null. */
    var justReady by mutableStateOf<PackId?>(null)

    /**
     * Set when the first download starts on Android 13+ without permission to notify: the screen
     * asks once (the download goes on whatever the answer). The screen sets it back.
     */
    var askNotifications by mutableStateOf(false)

    init {
        watchNetwork()
    }

    private fun watchNetwork() {
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return
        net = netOf(cm.getNetworkCapabilities(cm.activeNetwork))
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    changed(netOf(caps))
                }

                override fun onLost(network: Network) {
                    changed(Net.NONE)
                }
            })
        } catch (e: RuntimeException) {
            Log.w("ONIT", "no network callback", e)
        }
    }

    private fun netOf(caps: NetworkCapabilities?): Net = when {
        caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> Net.NONE
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) -> Net.UNMETERED
        else -> Net.METERED
    }

    @androidx.annotation.VisibleForTesting
    internal fun changed(n: Net) {
        if (n == net) return
        net = n
        pump()
    }

    /** The user changed the rule: waiting downloads are looked at again. */
    fun updateRule(r: NetworkRule) {
        prefs.updateRule(r)
        pump()
    }

    private fun bytesLeft(id: PackId): Long {
        val p = store.registry[id]
        return p.files.sumOf { f ->
            val dest = File(store.dir, f.name)
            // An old version's file of the same size may still differ: counted whole then.
            val size = f.downloadSize
            if (f.pinned && dest.length() == f.size && store.status(id).installed != Installed.UPDATE_AVAILABLE) 0L
            else size - File(store.dir, f.name + ".part").length().coerceIn(0L, size)
        }
    }

    /**
     * A tap on a download button: queues [ids] (those that can be downloaded), or asks first
     * ([question]) when they are too big for mobile data by the user's rule. Nothing starts before
     * the answer. [ask] false: that question isn't put up; nothing is queued then either.
     * @param translation a translation the user asked for needs [ids]: on mobile data it is asked about also where the rule
     * would only wait for Wi-Fi ("Wi-Fi only", or an earlier "Wait for Wi-Fi"), so it can always be downloaded now.
     * @param without see [MeteredQuestion].
     * @return what happens now ([NetDecision.WAIT_NETWORK]: the screen says it starts when online).
     */
    fun request(ids: Collection<PackId>, ask: Boolean = true, translation: Boolean = false, without: MeteredQuestion.Without? = null): NetDecision {
        val offerMobile = translation && ask && net == Net.METERED
        val want = ids.distinct().filter { id ->
            val s = store.status(id)
            s.installed != Installed.PENDING && s.installed != Installed.READY && !s.busy && (!s.waiting || offerMobile)
        }
        if (want.isEmpty()) return NetDecision.START
        // Terms that need accepting come first, for every pack of the tap in one question. START is
        // returned while the consent is pending (nothing is queued, so no "waits for a connection"
        // toast); acceptConsent() asks again and returns the real decision.
        val unaccepted = store.consent.needed(want.map { store.registry[it] })
        if (unaccepted.isNotEmpty()) {
            consentAsk = ConsentAsk(unaccepted, want)
            return NetDecision.START
        }
        val bytes = want.sumOf { bytesLeft(it) }
        var d = NetworkPolicy.decide(prefs.rule, net, bytes, mobileOk = false, asking = true)
        if (offerMobile && (d == NetDecision.WAIT_WIFI || want.any { store.status(it).waiting })) d = NetDecision.ASK
        if (d == NetDecision.ASK) {
            // What an earlier try left is over: this one asks again.
            for (id in want) if (store.status(id).job is Job.Failed) store.setJob(id, null)
            if (!ask) return d
            // A pending question about the Hebrew model is replaced: its wish ends (a new tap on "Use" starts it again).
            if (question?.packs?.any { isHebrewPack(it) } == true && !want.any { isHebrewPack(it) }) endHebrewWish()
            question = MeteredQuestion(want, bytes, without)
            return d
        }
        enqueue(want, waitForWifi = false, mobile = false)
        identityWithFaces(want, bytes)
        return d
    }

    /**
     * The model that groups faces into people comes with the face pack (unless the switch is off), and never delays it: queued after
     * it, never with a question of its own, and never over mobile data that the rule wouldn't allow for both without asking (then
     * it waits for Wi-Fi).
     */
    private fun identityWithFaces(asked: Collection<PackId>, askedBytes: Long) {
        if (PackId.FACES !in asked || PackId.IDENTITY in asked || !prefs.identityWanted) return
        val s = store.status(PackId.IDENTITY)
        if (s.installed == Installed.PENDING || s.installed == Installed.READY || s.busy || s.waiting) return
        if (store.consent.needed(listOf(store.registry[PackId.IDENTITY])).isNotEmpty()) return
        val wait = NetworkPolicy.companionWaits(prefs.rule, net, askedBytes + bytesLeft(PackId.IDENTITY))
        enqueue(listOf(PackId.IDENTITY), waitForWifi = wait, mobile = false)
    }

    /**
     * [request] for a translation the user asked for. @return the question it put up, for whoever waits on the answer
     * to [withdraw] if they give up; null when it put up none.
     */
    fun requestTranslation(ids: Collection<PackId>, ask: Boolean = true, without: MeteredQuestion.Without? = null): MeteredQuestion? {
        val before = question
        request(ids, ask, translation = true, without = without)
        return question.takeIf { it !== before }
    }

    /** Nobody waits for [q]'s answer any more: it closes, if it is still the open one. */
    fun withdraw(q: MeteredQuestion?) {
        if (q != null && question === q) question = null
    }

    /**
     * "Accept & download": the terms are recorded, and the tap goes on as it was (the network rule
     * still applies).
     * @return what [request] decides now ([NetDecision.WAIT_NETWORK]: the screen says it starts when online).
     */
    fun acceptConsent(): NetDecision {
        val a = consentAsk ?: return NetDecision.START
        consentAsk = null
        store.consent.accept(a.needed)
        return request(a.ids)
    }

    /** The consent was cancelled: nothing is queued and nothing is recorded. */
    fun declineConsent() {
        if (consentAsk?.ids?.any { isHebrewPack(it) } == true) endHebrewWish()
        consentAsk = null
    }

    /**
     * The answer to [question]: download now on mobile data, or wait for Wi-Fi. "Wait" holds every
     * pack it asked about until Wi-Fi (small ones too), or until "Download now" on one of them.
     */
    fun answer(downloadNow: Boolean) {
        val q = question ?: return
        question = null
        q.downloadNow = downloadNow
        // "Continue without translation" asks for nothing: each video's translation then goes by the rule.
        if (!downloadNow && q.without != null) return
        enqueue(q.packs, waitForWifi = !downloadNow, mobile = downloadNow)
        // ("Download now" was said to the sizes asked about, not to this one more.)
        identityWithFaces(q.packs, q.bytes)
    }

    /** The question closed without an answer: nothing is queued. */
    fun dismissQuestion() {
        if (question?.packs?.any { isHebrewPack(it) } == true) endHebrewWish()
        question = null
    }

    /** "Download now" on a download that waits for Wi-Fi. */
    fun downloadNow(id: PackId) {
        synchronized(lock) { queue.downloadNow(id) }
        pump()
    }

    private fun enqueue(ids: List<PackId>, waitForWifi: Boolean, mobile: Boolean) {
        if (ids.isEmpty()) return
        synchronized(lock) {
            queue.add(ids, waitForWifi = waitForWifi, mobile = mobile)
            for (id in ids) if (queue.active != id) store.setJob(id, Job.Queued)
        }
        pump()
    }

    /** Stops a download (its partial file is kept, to resume later) or takes it off the queue. */
    fun cancel(id: PackId) {
        // The wish ends with its own download: cancelling one Hebrew pack while the other is still live leaves it.
        if (isHebrewPack(id) && listOf(PackId.SPEECH_HE, PackId.SPEECH_HE_Q8).none { it != id && store.statuses[it]?.live == true }) endHebrewWish()
        val job: kotlinx.coroutines.Job?
        synchronized(lock) {
            job = if (queue.cancel(id)) activeJob.also { activeJob = null } else null
            store.setJob(id, null)
        }
        job?.cancel()
        pump()
    }

    /** True while something is queued, waiting or downloading. */
    val pending: Boolean get() = synchronized(lock) { !queue.isEmpty }

    /** A download is running now. */
    val running: Boolean get() = synchronized(lock) { queue.active != null }

    /** The pack downloading now, if any. */
    val current: PackId? get() = synchronized(lock) { queue.active }

    /** Looks at the queue again: marks what waits, pauses what may not go on, starts the next. */
    private fun pump() {
        var toPause: kotlinx.coroutines.Job? = null
        var started = false
        synchronized(lock) {
            // Installed and current (done while paused, or by another way): nothing to wait for.
            for (id in queue.ids) if (store.status(id).installed == Installed.READY) {
                queue.dropReady(id)
                if (isHebrewPack(id) && queue.active != id) hebrewInstalled()
                if (queue.active != id) store.setJob(id, null)
            }
            val plan = queue.plan(prefs.rule, net) { bytesLeft(it) }
            for ((id, d) in plan.decisions) {
                if (id == queue.active) continue
                store.setJob(
                    id,
                    when (d) {
                        NetDecision.START -> Job.Queued
                        NetDecision.WAIT_NETWORK -> Job.Waiting(wifi = false)
                        else -> Job.Waiting(wifi = true)
                    },
                )
            }
            val a = queue.active
            if (plan.pause && a != null) {
                toPause = activeJob
                val d = plan.decisions[a]
                store.setJob(a, Job.Waiting(wifi = d != NetDecision.WAIT_NETWORK))
            }
            plan.start?.let {
                start(it)
                started = true
            }
        }
        toPause?.cancel()
        if (started) {
            ModelDownloadService.start(app)
            if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.notificationsAsked &&
                app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                askNotifications = true
            }
        }
    }

    /** Called under [lock]. */
    private fun start(id: PackId) {
        val token = queue.started(id)
        store.setJob(id, Job.Downloading(0, store.registry[id].bytes))
        activeJob = scope.launch {
            var failed = false
            try {
                download(id)
                if (isHebrewPack(id)) hebrewInstalled()
                justReady = id
            } catch (e: CancellationException) {
                // Cancelled by the user or paused by the network (then it waits in the queue).
            } catch (e: Exception) {
                Log.w("ONIT", "model ${id.key} not downloaded", e)
                failed = true
                if (isHebrewPack(id)) endHebrewWish()
                store.setJob(id, Job.Failed(reasonOf(e)))
            } finally {
                synchronized(lock) {
                    val left = queue.ended(id, token, ready = store.status(id).installed == Installed.READY)
                    // Done, or cancelled and not asked for again: no progress left showing (a late
                    // progress report included). A paused one, or one asked for again, gets its
                    // state from pump().
                    if (!failed && (left || id !in queue)) store.setJob(id, null)
                    if (queue.active == null) activeJob = null
                }
                pump()
            }
        }
    }

    private fun reasonOf(e: Exception): FailReason = when (e) {
        is NoSpace -> FailReason.NO_SPACE
        is Downloader.ChecksumMismatch -> FailReason.CHECKSUM
        is Downloader.HttpStatus, is Downloader.RefusedUrl -> FailReason.SERVER
        else -> FailReason.NETWORK
    }

    private class NoSpace : IOException("not enough space")

    /**
     * Downloads every file of [id] that isn't there yet. An installed pack (an update) gets its
     * new files under other names, switched in when nothing uses the pack ([ModelStore.finishUpdate]):
     * files in use are never overwritten.
     */
    private suspend fun download(id: PackId) {
        val p = store.registry[id]
        val total = p.bytes
        val update = store.status(id).usable
        var before = 0L
        val ctx = kotlin.coroutines.coroutineContext
        for (f in p.files) {
            val current = File(store.dir, f.name)
            if (Hashing.matches(current, f) { !ctx.isActive }) {
                before += f.downloadSize
                continue
            }
            val dest = if (update) store.stagedFile(f.name) else current
            if (update && Hashing.matches(dest, f) { !ctx.isActive }) {
                before += f.downloadSize
                continue
            }
            // Not in use (the pack isn't installed): an older file that isn't the registry's goes
            // now (a different Hebrew model of the same name, say), not after the new one is in.
            if (!update && current.exists()) current.delete()
            val part = File(store.dir, dest.name + ".part")
            val size = f.downloadSize
            // A compressed download is unpacked beside itself: room for both.
            val need = size - part.length().coerceIn(0L, size) + (if (f.packed) f.size else 0L)
            val free = runCatching { StatFs(store.dir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
            if (free < need + SPACE_MARGIN) throw NoSpace()
            val base = before
            store.setJob(id, Job.Downloading(base + part.length().coerceIn(0L, size), total))
            downloader.fetch(
                f, part, dest,
                cancelled = { !ctx.isActive },
                onVerifying = { store.setJob(id, Job.Verifying) },
                onBytes = { b -> store.setJob(id, Job.Downloading(base + b, total)) },
            )
            before += size
        }
        val ok = if (update) store.finishUpdate(id) else store.markInstalled(id)
        if (!ok) throw IOException("pack ${id.key} incomplete")
    }

    companion object {
        /** Kept free beyond the file itself. */
        private const val SPACE_MARGIN = 50L * 1_000_000L

        @Volatile private var instance: ModelDownloads? = null

        fun get(context: Context): ModelDownloads {
            instance?.let { return it }
            return synchronized(this) { instance ?: ModelDownloads(context).also { instance = it } }
        }

        /** Tests only: the next [get] makes a new one, for the test's own application. */
        @androidx.annotation.VisibleForTesting
        internal fun resetForTest() {
            instance = null
        }
    }
}

/** The Hebrew speech packs: the "use the Hebrew model" wish follows whichever tier the card downloads (the default tier of the phone). */
internal fun isHebrewPack(id: PackId): Boolean = id == PackId.SPEECH_HE || id == PackId.SPEECH_HE_Q8
