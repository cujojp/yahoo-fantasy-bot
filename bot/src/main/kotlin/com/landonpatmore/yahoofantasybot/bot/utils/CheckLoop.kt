package com.landonpatmore.yahoofantasybot.bot.utils

import io.reactivex.rxjava3.core.Observable
import io.reactivex.rxjava3.core.Scheduler
import io.reactivex.rxjava3.disposables.CompositeDisposable
import io.reactivex.rxjava3.disposables.Disposable
import io.reactivex.rxjava3.schedulers.Schedulers
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Runs a check on an interval and keeps it running.
 *
 * Nothing the check throws may reach the interval: RxJava ends an interval for good when
 * its subscriber throws, and the rest of the process carries on as if nothing happened.
 *
 * The watchdog covers a check that never returns. It looks at whether checks are finishing,
 * not whether they succeed, so a Yahoo or database outage doesn't use up Railway's restarts.
 */
class CheckLoop(
    private val checkScheduler: Scheduler = Schedulers.computation(),
    // Its own thread: a hung check must not be able to block the watchdog.
    private val watchdogScheduler: Scheduler = Schedulers.newThread(),
    private val nowSeconds: () -> Long = { TimeUnit.NANOSECONDS.toSeconds(System.nanoTime()) },
    private val onStalled: () -> Unit = ::restartProcess
) {
    private val lastProgress = AtomicLong(nowSeconds())

    /** Call during a long check, such as a batch of posts, to show it isn't stuck. */
    fun recordProgress() = lastProgress.set(nowSeconds())

    fun start(check: () -> Unit): Disposable {
        recordProgress()

        val checks = Observable.interval(0, CHECK_INTERVAL_SECONDS, TimeUnit.SECONDS, checkScheduler)
            .subscribe {
                try {
                    check()
                } catch (e: Throwable) {
                    println("[CheckLoop] ERROR during check, retrying in $CHECK_INTERVAL_SECONDS seconds: $e")
                    e.printStackTrace()
                }
                recordProgress()
            }

        val watchdog = Observable.interval(WATCHDOG_INTERVAL_SECONDS, TimeUnit.SECONDS, watchdogScheduler)
            .filter { nowSeconds() - lastProgress.get() >= STALL_LIMIT_SECONDS }
            .take(1)
            .subscribe {
                println("[CheckLoop] No check has finished in $STALL_LIMIT_SECONDS seconds, restarting")
                onStalled()
            }

        return CompositeDisposable(checks, watchdog)
    }

    companion object {
        const val CHECK_INTERVAL_SECONDS = 15L
        const val WATCHDOG_INTERVAL_SECONDS = 30L
        const val STALL_LIMIT_SECONDS = 10 * 60L
    }
}

/**
 * Exits with a failure so Railway's ON_FAILURE policy starts the bot again. halt() skips
 * shutdown hooks, which could hang on whatever the check is stuck on.
 */
private fun restartProcess() {
    System.out.flush()
    Runtime.getRuntime().halt(1)
}
