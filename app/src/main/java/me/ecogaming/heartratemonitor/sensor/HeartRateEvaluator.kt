package me.ecogaming.heartratemonitor.sensor

import android.content.Context
import androidx.annotation.ColorRes
import me.ecogaming.heartratemonitor.R
import me.ecogaming.heartratemonitor.database.HeartRateHistoryEntry
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Evaluates a completed heart rate measurement across clinical resting ranges (AHA/Mayo),
 * rhythm stability, optical sample reliability, and personal historical baseline.
 */
object HeartRateEvaluator {

    enum class VerdictLevel {
        OPTIMAL,
        GOOD,
        BORDERLINE,
        ATTENTION
    }

    data class EvaluationReport(
        val bpm: Int,
        val minBpm: Int,
        val maxBpm: Int,
        val jitterBpm: Int,
        val durationSec: Int,
        val sampleCount: Int,
        val precisionPercent: Int,
        val level: VerdictLevel,
        @ColorRes val accentColorRes: Int,
        val headline: String,
        val verdictBadge: String,
        val clinicalDetail: String,
        val stabilityLabel: String,
        val hrvStressLabel: String,
        val reliabilityLabel: String,
        val baselineComparison: String,
        val recommendation: String
    )

    fun evaluate(
        context: Context,
        snapshot: HeartRateAnalyzer.Snapshot,
        durationSec: Int,
        previousHistory: List<HeartRateHistoryEntry>
    ): EvaluationReport {
        val bpm = snapshot.filteredAverage.takeIf { it > 0 } ?: snapshot.liveBpm
        val spread = if (snapshot.minBpm > 0 && snapshot.maxBpm > 0) {
            snapshot.maxBpm - snapshot.minBpm
        } else {
            0
        }

        val (level, colorRes, badgeRes, headlineRes, detailRes, recRes) = when {
            bpm < 50 -> ResultTuple(
                VerdictLevel.ATTENTION,
                R.color.zone_amber,
                R.string.eval_badge_attention,
                R.string.eval_title_very_low,
                R.string.eval_detail_very_low,
                R.string.eval_rec_very_low
            )
            bpm < 60 -> ResultTuple(
                VerdictLevel.GOOD,
                R.color.zone_green,
                R.string.eval_badge_athletic,
                R.string.eval_title_athletic,
                R.string.eval_detail_athletic,
                R.string.eval_rec_athletic
            )
            bpm <= 75 -> ResultTuple(
                VerdictLevel.OPTIMAL,
                R.color.zone_green,
                R.string.eval_badge_optimal,
                R.string.eval_title_optimal,
                R.string.eval_detail_optimal,
                R.string.eval_rec_optimal
            )
            bpm <= 90 -> ResultTuple(
                VerdictLevel.GOOD,
                R.color.zone_green,
                R.string.eval_badge_good,
                R.string.eval_title_normal,
                R.string.eval_detail_normal,
                R.string.eval_rec_normal
            )
            bpm <= 100 -> ResultTuple(
                VerdictLevel.BORDERLINE,
                R.color.zone_amber,
                R.string.eval_badge_borderline,
                R.string.eval_title_high_normal,
                R.string.eval_detail_high_normal,
                R.string.eval_rec_high_normal
            )
            bpm <= 120 -> ResultTuple(
                VerdictLevel.ATTENTION,
                R.color.zone_orange,
                R.string.eval_badge_elevated,
                R.string.eval_title_elevated,
                R.string.eval_detail_elevated,
                R.string.eval_rec_elevated
            )
            else -> ResultTuple(
                VerdictLevel.ATTENTION,
                R.color.pulse_crimson,
                R.string.eval_badge_very_high,
                R.string.eval_title_very_high,
                R.string.eval_detail_very_high,
                R.string.eval_rec_very_high
            )
        }

        val stabilityLabel = when {
            snapshot.sampleCount < 3 -> context.getString(R.string.eval_stability_insufficient)
            snapshot.jitterBpm <= 3 && spread <= 8 -> context.getString(R.string.eval_stability_very_steady, snapshot.jitterBpm)
            snapshot.jitterBpm <= 6 && spread <= 15 -> context.getString(R.string.eval_stability_normal, snapshot.jitterBpm)
            else -> context.getString(R.string.eval_stability_irregular, snapshot.jitterBpm)
        }

        val rmssd = snapshot.rmssdMs
        val hrvStressLabel = when {
            rmssd == null -> context.getString(R.string.eval_hrv_insufficient)
            rmssd >= 45 -> context.getString(R.string.eval_hrv_relaxed, rmssd)
            rmssd >= 25 -> context.getString(R.string.eval_hrv_balanced, rmssd)
            rmssd >= 15 -> context.getString(R.string.eval_hrv_moderate_stress, rmssd)
            else -> context.getString(R.string.eval_hrv_high_stress, rmssd)
        }

        val reliabilityLabel = when {
            snapshot.precisionPercent >= 80 && snapshot.sampleCount >= 5 ->
                context.getString(R.string.eval_reliability_high, snapshot.sampleCount, durationSec)
            snapshot.precisionPercent >= 50 && snapshot.sampleCount >= 3 ->
                context.getString(R.string.eval_reliability_medium, snapshot.sampleCount, durationSec)
            else ->
                context.getString(R.string.eval_reliability_low, snapshot.sampleCount, durationSec)
        }

        val baselineComparison = if (previousHistory.size >= 2) {
            val histAvg = previousHistory.map { it.heartRateValue }.average().roundToInt()
            val diff = bpm - histAvg
            when {
                abs(diff) <= 5 -> context.getString(R.string.eval_baseline_same, histAvg)
                diff > 0 -> context.getString(R.string.eval_baseline_higher, diff, histAvg)
                else -> context.getString(R.string.eval_baseline_lower, abs(diff), histAvg)
            }
        } else {
            context.getString(R.string.eval_baseline_first)
        }

        val baseRec = context.getString(recRes)
        val recommendation = if (snapshot.sampleCount < 4 || snapshot.jitterBpm > 6) {
            "$baseRec ${context.getString(R.string.eval_rec_repeat_tip)}"
        } else {
            baseRec
        }

        return EvaluationReport(
            bpm = bpm,
            minBpm = snapshot.minBpm.takeIf { it > 0 } ?: bpm,
            maxBpm = snapshot.maxBpm.takeIf { it > 0 } ?: bpm,
            jitterBpm = snapshot.jitterBpm,
            durationSec = durationSec,
            sampleCount = snapshot.sampleCount,
            precisionPercent = snapshot.precisionPercent,
            level = level,
            accentColorRes = colorRes,
            headline = context.getString(headlineRes),
            verdictBadge = context.getString(badgeRes),
            clinicalDetail = context.getString(detailRes),
            stabilityLabel = stabilityLabel,
            hrvStressLabel = hrvStressLabel,
            reliabilityLabel = reliabilityLabel,
            baselineComparison = baselineComparison,
            recommendation = recommendation
        )
    }

    private data class ResultTuple(
        val level: VerdictLevel,
        @ColorRes val colorRes: Int,
        val badgeRes: Int,
        val headlineRes: Int,
        val detailRes: Int,
        val recRes: Int
    )
}
