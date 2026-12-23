package com.pelonot.domain.social

import com.pelonot.domain.identity.Avatar
import com.pelonot.domain.model.LiveLeaderboard
import kotlin.math.max

/** A real rider's best finished class ride at the current class's authored length. */
data class DurationFinishTarget(
    val localUserId: Int?,
    val accountId: String?,
    val name: String,
    val bestKj: Double,
    val isYou: Boolean,
    val classBestKj: Double? = null
)

/** A final score to chase, distinct from a past ride's score at this second. */
data class FinishChase(
    val target: DurationFinishTarget,
    val remainingKj: Double,
    val remainingSec: Int,
    val durationSec: Int
) {
    val passed: Boolean get() = remainingKj <= 0.0
}

object DurationFinishTargets {
    /** Local identity wins, but the higher verified final total survives a cross-bike copy. */
    fun merge(
        local: List<DurationFinishTarget>,
        cloud: List<DurationFinishTarget>
    ): List<DurationFinishTarget> {
        val byAccount = cloud.filter { it.accountId != null }.associateBy { it.accountId }
        val localAccounts = local.mapNotNull { it.accountId }.toSet()
        return local.map { rider ->
            val other = byAccount[rider.accountId]
            if (other == null) rider else rider.copy(
                bestKj = max(rider.bestKj, other.bestKj),
                classBestKj = listOfNotNull(rider.classBestKj, other.classBestKj).maxOrNull()
            )
        } + cloud.filterNot { it.accountId in localAccounts }
    }

    /** Keep your lifetime best and the nearest other rider's final target visible. */
    fun chases(
        targets: List<DurationFinishTarget>,
        currentKj: Double,
        elapsedSec: Int,
        durationSec: Int
    ): List<FinishChase> {
        if (durationSec <= 0 || elapsedSec >= durationSec) return emptyList()
        val usable = targets.filter { it.bestKj > 0.0 }
        val own = usable.filter { it.isYou }.maxByOrNull { it.bestKj }
        val other = usable.filterNot { it.isYou }
            .minWithOrNull(compareBy<DurationFinishTarget> {
                if (it.bestKj > currentKj) it.bestKj - currentKj else Double.POSITIVE_INFINITY
            }.thenByDescending { it.bestKj })
        return listOfNotNull(own, other).map { target ->
            FinishChase(target, target.bestKj - currentKj,
                (durationSec - elapsedSec).coerceAtLeast(0), durationSec)
        }
    }

    /**
     * Converts duration bests (e.g. cloud friends or local riders whose best at
     * this length was on another class) into paced leaderboard ghosts so every
     * row on the board speaks the same "as it stands" kJ number and visual
     * language. Riders already present in [existing] are skipped.
     */
    fun toPacedGhosts(
        targets: List<DurationFinishTarget>,
        durationSec: Int,
        existing: List<LiveLeaderboard.Ghost>
    ): List<LiveLeaderboard.Ghost> {
        if (durationSec <= 0) return emptyList()
        val hasOwnBest = existing.any { it.kind == GhostKind.YourBest }
        val existingUserIds = existing
            .mapNotNull { it.identity?.localUserId?.takeIf { id -> id > 0 } }
            .toSet()
        val existingNames = existing
            .filter { it.kind.isPerson }
            .map { (it.identity?.name ?: it.name).lowercase() }
            .toSet()

        return buildList {
            for (target in targets) {
                if (target.bestKj <= 0.0) continue
                val trace = GhostRider.paceTrace(target.bestKj, durationSec)
                if (trace.isEmpty) continue

                if (target.isYou) {
                    if (hasOwnBest) continue
                    add(
                        LiveLeaderboard.Ghost(
                            name = "${durationSec / 60}m best",
                            trace = trace,
                            kind = GhostKind.YourBest
                        )
                    )
                } else {
                    val name = target.name.ifBlank { "Rider" }
                    val alreadyOnBoard =
                        (target.localUserId != null && target.localUserId in existingUserIds) ||
                            name.lowercase() in existingNames
                    if (alreadyOnBoard) continue
                    val avatarSeed = target.localUserId
                        ?: target.accountId?.hashCode()
                        ?: name.hashCode()
                    add(
                        LiveLeaderboard.Ghost(
                            name = name,
                            trace = trace,
                            kind = GhostKind.Human,
                            identity = RaceIdentity(
                                localUserId = target.localUserId ?: 0,
                                name = name,
                                avatar = Avatar.defaultFor(avatarSeed),
                                level = null,
                                ftpWatts = null
                            ),
                            subtitle = "${durationSec / 60}M BEST"
                        )
                    )
                }
            }
        }
    }
}
