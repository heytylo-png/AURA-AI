package com.example.ui.screens

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.apartment.ApartmentPrefs
import com.example.viewmodel.readChatIdentity
import kotlinx.coroutines.*
import java.util.Calendar

// Activity and JobService callbacks, reservations and message commits all run on main.
internal object BackgroundInitiative {
    private const val ID = 23801
    private const val CHANNEL = "apartment_updates"
    private var started = 0
    var generation = 0L
        private set
    val away get() = started == 0

    fun visible(context: Context) {
        started++
        generation++
        context.getSystemService(JobScheduler::class.java)?.cancel(ID)
    }

    fun hidden(context: Context, schedule: Boolean) {
        started = (started - 1).coerceAtLeast(0)
        if (!away || !schedule) return
        val store = InitiativeStore(context)
        val config = store.read()
        if (!config.enabled || !config.background || store.waiting || !cloud(context)) return
        val thread = GroupThread(context)
        val now = Calendar.getInstance()
        config.backgroundOpener(thread.readMembers(), thread.read(), store.previous,
            now.timeInMillis, store.waiting, store.used(now)) ?: return
        val job = JobInfo.Builder(ID, ComponentName(context, InitiativeJob::class.java))
            .setMinimumLatency(config.backgroundDelay(now))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { context.getSystemService(JobScheduler::class.java)?.schedule(job) }
    }

    fun cloud(context: Context) = context.getSharedPreferences("aura_privacy_prefs", 0)
        .getBoolean("cloud_chat_enabled", false)

    fun notify(context: Context) {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 26) manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Apartment replies", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, ID, Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        manager.notify(ID, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle("Apartment").setContentText("New group message")
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true).setContentIntent(open).build())
    }
}

class InitiativeJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (!BackgroundInitiative.away || task?.isActive == true) return false
        val epoch = BackgroundInitiative.generation
        task = scope.launch {
            try {
                withTimeoutOrNull(60_000L) { attempt(epoch) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // No retries. The shared allowance counts failed attempts.
            } finally {
                if (isActive) jobFinished(params, false)
            }
        }
        return true
    }

    private suspend fun attempt(epoch: Long) {
        val store = InitiativeStore(this)
        val config = store.read()
        val thread = GroupThread(this)
        val members = thread.readMembers()
        val lines = thread.read()
        fun eligible() = BackgroundInitiative.away && BackgroundInitiative.generation == epoch &&
            BackgroundInitiative.cloud(this) && config == store.read() &&
            ("Nova" !in members || ApartmentPrefs(this).novaEnabled)
        if (!eligible()) return
        val now = Calendar.getInstance()
        val name = config.backgroundOpener(members, lines, store.previous, now.timeInMillis,
            store.waiting, store.used(now)) ?: return
        val nickname = thread.nickname
        val speakers = RoomSpeakers()
        val recent = lines.lastOrNull { it.speaker == "User" }?.sentAt ?: return
        var notified = false
        SideConversation.play(config, members, lines, name, nickname,
            current = { snapshot ->
                val clock = Calendar.getInstance()
                eligible() && !config.quiet(clock.get(Calendar.HOUR_OF_DAY)) &&
                    clock.timeInMillis - recent in 0L until 86_400_000L &&
                    clock.get(Calendar.YEAR) == now.get(Calendar.YEAR) &&
                    clock.get(Calendar.DAY_OF_YEAR) == now.get(Calendar.DAY_OF_YEAR) &&
                    thread.readMembers() == members && thread.read() == snapshot &&
                    thread.nickname == nickname
            },
            reserve = { speaker, turn -> store.reserveAway(speaker, turn) },
            request = { speaker, snapshot, opener ->
                val note = thread.note(speaker)
                val memories = GroupRecall.select(speaker, snapshot) {
                    GroupRecall.active(thread.journal(it), snapshot)
                }
                val timing = GroupTiming.context(thread.shareTiming, snapshot.last().sentAt, null, System.currentTimeMillis())
                val identity = if (speaker == "Star")
                    readChatIdentity(getSharedPreferences("aura_identity_prefs", 0)) else null
                withContext(Dispatchers.IO) {
                    speakers.reply(speaker, snapshot, null, null, groupChat = true, members = members,
                        note = note, nickname = nickname, memories = memories, initiate = opener,
                        optional = !opener, timing = timing, backgroundIdentity = identity,
                        sideChat = config.awayTurns > 1, stickers = StickerPack(this@InitiativeJob).enabled)
                }
            },
            saveReaction = thread::save,
            publish = { line, snapshot ->
                thread.save(snapshot)
                thread.consider(line, members)
                if (!notified && config.notifyReply) {
                    notified = true
                    BackgroundInitiative.notify(this)
                }
            })
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
