package com.pelonot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.pelonot.data.local.entity.FtpChangeSource
import com.pelonot.domain.identity.Avatar
import com.pelonot.domain.model.NewProfile
import com.pelonot.data.local.entity.UserEntity
import com.pelonot.data.local.entity.WorkoutEntity
import com.pelonot.data.repository.AccountRepository
import com.pelonot.data.repository.AppSettings
import com.pelonot.domain.cloud.AccountState
import com.pelonot.data.repository.ClassPlan
import com.pelonot.data.repository.AlertRepository
import com.pelonot.data.repository.ClassRepository
import com.pelonot.data.repository.DashboardStats
import com.pelonot.domain.backup.BackupReminder
import com.pelonot.domain.progress.FtpAssessment
import com.pelonot.domain.progress.FtpPoint
import com.pelonot.domain.progress.FtpTrend
import com.pelonot.domain.progress.RiderLevel
import com.pelonot.domain.progress.RidingHistory
import com.pelonot.domain.progress.RidingIntensity
import com.pelonot.domain.progress.RidingTotals
import com.pelonot.domain.social.HouseholdRider
import com.pelonot.domain.social.mergeHouseholdActivity
import com.pelonot.domain.chart.ClassProfile
import com.pelonot.domain.suggest.ClassSuggestion
import com.pelonot.domain.suggest.ClassToRide
import com.pelonot.domain.suggest.RiderRides
import com.pelonot.domain.suggest.SuggestableClass
import android.content.Intent
import com.pelonot.data.repository.SettingsRepository
import com.pelonot.data.repository.StoredAlert
import com.pelonot.data.repository.UpdateCheck
import com.pelonot.data.repository.UpdateInstallCoordinator
import com.pelonot.data.repository.UpdateInstallState
import com.pelonot.data.repository.UpdateRepository
import com.pelonot.data.repository.UserRepository
import com.pelonot.data.repository.WorkoutRepository
import com.pelonot.domain.update.UpdateDecision
import com.pelonot.domain.update.UpdateManifest
import com.pelonot.data.service.ActiveRide
import com.pelonot.data.service.RideInProgress
import com.pelonot.di.ServiceLocator
import com.pelonot.data.remote.SupabaseSyncRepository
import com.pelonot.data.remote.SyncOutcome
import com.pelonot.data.remote.dto.fromIso8601
import com.pelonot.domain.model.ClassLeaderboard
import com.pelonot.domain.model.ClassBoardLoad
import com.pelonot.domain.model.CloudBoardState
import com.pelonot.domain.model.CloudStandings
import com.pelonot.domain.model.RidesOfThisLength
import com.pelonot.domain.social.ClassRival
import com.pelonot.domain.model.RideInterruption
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * An orphaned ride and how long it has been one (8.3d).
 *
 * The two travel together because the second decides what may be offered for
 * the first: *resume* is only an honest answer while picking the ride up is
 * still the same ride, which is a question about elapsed time rather than about
 * the row.
 *
 * [interruption] is nullable because the row can go between the two reads that
 * produce this, and an absent answer must not read as a resumable one.
 */
data class InterruptedRide(
    val workout: WorkoutEntity,
    val interruption: RideInterruption?
) {
    /** Whether *resume* is one of the answers the rider may give. */
    val canResume: Boolean get() = interruption?.isResumable == true
}

/**
 * Everything the navigation graph needs, sourced from Room and DataStore.
 *
 * @property isLoading True until the first emission from every source, so the
 *   UI can tell "no profiles yet" apart from "profiles not loaded yet". The
 *   previous code could not distinguish these and briefly rendered an empty
 *   profile grid on every launch.
 */
data class AppUiState(
    val settings: AppSettings = AppSettings(),
    val profiles: List<UserEntity> = emptyList(),
    val classes: List<ClassPlan> = emptyList(),
    val classRecords: Map<String, com.pelonot.domain.model.ClassRecord> = emptyMap(),
    val dashboardStats: DashboardStats = DashboardStats(),
    /**
     * Who else on this bike has ridden in the last 30 days (24.2, 22.5.4). Empty for a
     * household of one, for a household that has opted out, and for a week
     * nobody rode — all of which draw nothing.
     */
    val householdRecent: List<HouseholdRider> = emptyList(),
    /** The newest rides on this bike, with their ride-linked good news (22.8.7). */
    val householdActivity: List<com.pelonot.domain.social.HouseholdActivity> = emptyList(),
    val socialFeedState: SocialFeedState = SocialFeedState.Offline,
    val kudosPendingId: String? = null,
    val socialError: String? = null,
    /**
     * The selected rider's FTP over time (PLAN 7.10.2 / 22.1.4). Empty for a
     * guest, and a single point for a rider whose FTP has never moved — both of
     * which draw no trend.
     */
    val ftpTrend: FtpTrend = FtpTrend(),
    /** How much and how often, for the dashboard's card and its screen (16.3.2, 16.3.5). */
    val ridingHistory: RidingHistory = RidingHistory(),

    /**
     * Everything the app has told this rider about themselves, newest first
     * (PLAN 27.4.1).
     *
     * Empty for a guest and empty for a rider who has earned nothing, and those
     * two are the same on screen for once: neither has a record book, and the
     * card that opens one is not drawn (22.2.3 — never an empty panel).
     */
    val alerts: List<StoredAlert> = emptyList(),
    /**
     * How hard the last 30 days were (21.4.3), for the third card on the same
     * screen.
     *
     * Beside [ridingHistory] rather than inside it, because the two are built
     * from different tables: the history is three columns off `workouts` and
     * this one has to reach the per-second record. Keeping them apart is what
     * lets the cheap one stay cheap.
     */
    val ridingIntensity: RidingIntensity = RidingIntensity(),
    /**
     * Every profile's level (26.4), keyed by profile.
     *
     * The one figure in this state that is not windowed, and the only one that
     * cannot go down. A profile with no finished rides is **absent** rather
     * than present at level 1 — [levelFor] is what turns each absence into the
     * answer a screen should draw, and the two absences differ: level 1 for a
     * rider who has not ridden, no level at all for a guest.
     */
    val riderLevels: Map<Int, RiderLevel> = emptyMap(),
    val riderFtpVerified: Map<Int, Boolean> = emptyMap(),
    /**
     * The class the dashboard offers, and why (22.8.6). Null only while the
     * library is still loading — a rider with no history has a suggestion too,
     * and is the one who needs it most.
     */
    val suggestion: ClassSuggestion? = null,
    /**
     * The shape of that same class — blocks, at their zone, across its length
     * (22.9.4).
     *
     * **Derived beside [suggestion] and from its own id**, never looked up
     * again by the screen that draws it. A profile fetched a second time is a
     * second answer to *which class is this*, and the failure it produces is
     * the worst kind: a card naming one class and drawing the shape of
     * another, which looks like a working feature. Same family as 20.4.7's two
     * pairing triggers and 12.7's two effort cards.
     *
     * Null when the library has not loaded, and empty-blocked when the class's
     * `intervals_json` would not decode — `ClassProfileChart` draws nothing for
     * either, which is the honest answer rather than a placeholder.
     */
    val suggestionProfile: ClassProfile? = null,
    /**
     * A few more places to start, for a rider with nothing behind them
     * (22.9.5).
     *
     * **Empty for everybody else**, and that is the gate rather than a
     * coincidence: this exists to fill the fold on the one screen that cannot
     * fill itself, and a rider with history has three glance cards and a rail
     * in the same space. `ClassToRide.startingPoints` says why the row is a
     * choice about *length* and not the three shortest classes.
     *
     * Each carries its own shape, resolved from its own id at the same moment
     * for the same reason [suggestionProfile] is: a card naming one class and
     * drawing another looks like a working feature.
     */
    val startingPoints: List<StartingPoint> = emptyList(),
    /**
     * How much riding a backup would be protecting (PLAN 23.3.1). Only *due*
     * once ten rides have gone by unprotected, and the dashboard draws nothing
     * until then.
     */
    val backupReminder: BackupReminder = BackupReminder.None,
    val isLoading: Boolean = true,
    /**
     * A ride the app was killed in the middle of. Non-null means the rider is
     * about to be asked what to do with it.
     */
    val recoverableWorkout: InterruptedRide? = null,
    /**
     * A ride recording right now (11.1a.5). Non-null on a cold start means the
     * app was opened while a class was already running — from the notification,
     * the launcher, or the strip after the task was swiped away — and the rider
     * is looking for the ride, not the profile picker.
     */
    val activeRide: ActiveRide? = null,
    /**
     * A newer build than this one, offered and not yet declined (PLAN 30.4.4).
     *
     * **Null while a ride is running**, and that is the point rather than an
     * oversight — installing replaces the process, so nothing may prompt for
     * it mid-ride. This is the live answer to "is `WorkoutService` idle",
     * asked of [RideInProgress] rather than of the database, for the same
     * reason [recoverableWorkout] is: a ride in progress is `is_complete = 0`
     * exactly like a crashed one, and only the service can tell the two apart.
     */
    val updateOffer: UpdateManifest? = null,
    /** Whether this tablet currently holds an active cloud session. */
    val accountState: AccountState = AccountState.Unknown
) {
    val selectedProfile: UserEntity?
        get() = profiles.firstOrNull { it.localUserId == settings.lastProfileId }

    /**
     * One profile's level, with both absent cases answered here rather than at
     * every call site (26.4).
     *
     * **A profile with no rides is level 1; a guest has no level at all**, and
     * the difference is the whole of it. Level 1 is *the start* — a real answer
     * to a rider whose first ride will move it. A guest's rides are filed
     * against nobody, so a guest can never leave level 1 however much they
     * ride: drawing the badge for them would promise a ladder that does not
     * exist. Absent is a claim, and it is a different claim from 1.
     */
    fun levelFor(profileId: Int?): RiderLevel? =
        if (profileId == null) null else riderLevels[profileId] ?: RiderLevel.of(RidingTotals())

    /** The rider whose dashboard is on screen, or null for a guest. */
    val selectedRiderLevel: RiderLevel? get() = levelFor(settings.lastProfileId)
}

/** An empty shared feed and a failed request are different answers (PLAN 18.10). */
enum class SocialFeedState { Offline, Loading, Ready, Unavailable }

/**
 * Replaces reading Room directly from inside composables, which ran database
 * queries on every recomposition path and lost all its state on rotation.
 */
@Suppress("OPT_IN_USAGE") // flatMapLatest
class AppViewModel(
    private val settingsRepository: SettingsRepository,
    private val userRepository: UserRepository,
    classRepository: ClassRepository,
    private val workoutRepository: WorkoutRepository,
    private val alertRepository: AlertRepository,
    private val syncRepository: SupabaseSyncRepository,
    private val updateRepository: UpdateRepository,
    private val updateInstallCoordinator: UpdateInstallCoordinator,
    accountRepository: AccountRepository
) : ViewModel() {

    /**
     * Checked once at launch rather than through `WorkoutService`.
     *
     * The service does expose this, but nothing binds to it on a cold start —
     * which is exactly the case a crash leaves behind — so the prompt would
     * never have appeared.
     */
    private val _recoverableWorkout = MutableStateFlow<InterruptedRide?>(null)

    /**
     * The once-a-day check (30.3.3), run at launch and nowhere else — the
     * note asks for *"when he opens the app"* and that is the whole
     * requirement, so there is no polling and no background work.
     */
    private val _updateOffer = MutableStateFlow<UpdateManifest?>(null)

    init {
        viewModelScope.launch { refreshRecoverableWorkout() }
        viewModelScope.launch { checkForUpdate() }
    }

    private suspend fun checkForUpdate() {
        val result = updateRepository.check()
        val decision = (result as? UpdateCheck.Decided)?.decision
        _updateOffer.value = (decision as? UpdateDecision.Offer)?.manifest
    }

    /** *Not now* on the update prompt (30.4.5) — refused for this version, not forever. */
    fun declineUpdate(manifest: UpdateManifest) {
        viewModelScope.launch {
            settingsRepository.declineUpdate(manifest.versionCode)
            _updateOffer.value = null
        }
    }

    /**
     * Shared with Settings' own *Check for updates now* — see
     * [UpdateInstallCoordinator]'s own KDoc for why there is one instance.
     */
    val installState: StateFlow<UpdateInstallState> = updateInstallCoordinator.state

    fun installUpdate(manifest: UpdateManifest) {
        viewModelScope.launch { updateInstallCoordinator.install(manifest) }
    }

    fun unknownSourcesSettingsIntent(): Intent = updateInstallCoordinator.unknownSourcesSettingsIntent()

    /**
     * Re-reads the orphan, if any, together with how long it has been sitting
     * there (8.3d).
     *
     * The two are read at the same moment and kept together because the second
     * decides what the rider may be offered for the first: *resume* is only an
     * honest option while picking the ride up is still the same ride, and that
     * is a question about elapsed time, not about the row.
     */
    private suspend fun refreshRecoverableWorkout() {
        val workout = workoutRepository.findRecoverableWorkout()
        _recoverableWorkout.value = workout?.let {
            InterruptedRide(
                workout = it,
                interruption = workoutRepository.interruptionFor(it.id)
            )
        }
    }

    private val dashboardStats = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            // A guest has no history to summarise.
            if (profileId == null) flowOf(DashboardStats())
            else workoutRepository.observeDashboardStats(profileId)
        }

    /**
     * The two ride-shaped questions, paired so the state combine stays inside
     * the five-flow typed overload: is there a ride to recover, and is there
     * one running right now. They are mutually exclusive by construction —
     * 8.3b excludes the live ride from the first — and the UI treats them very
     * differently, so they travel together and are read apart.
     */
    private data class RuntimeStatus(
        val recoverable: InterruptedRide?,
        val active: ActiveRide?,
        val updateOffer: UpdateManifest?,
        val accountState: AccountState
    )

    private val rideStatus = combine(
        _recoverableWorkout,
        RideInProgress.active,
        _updateOffer,
        accountRepository.accountState
    ) { recoverable, active, updateOffer, accountState ->
        RuntimeStatus(recoverable, active, updateOffer, accountState)
    }

    /** The selected rider's FTP over time (7.10.2, and 16.3.1's screen). */
    private val ftpTrend = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            // A guest has no profile, so no FTP and no history of one.
            if (profileId == null) flowOf(FtpTrend())
            else userRepository.observeFtpHistory(profileId).flatMapLatest { entries ->
                val points = entries.map { entry ->
                    FtpPoint(entry.ftpWatts, entry.changedAt, entry.source, entry.workoutId)
                }
                combine(
                    workoutRepository.observeFtpEvidence(profileId),
                    workoutRepository.observeFtpAnswerAt(profileId),
                    workoutRepository.observeStrongestFtpEvidence(profileId,
                        points.lastOrNull()?.atEpochMs ?: 0L, points.lastOrNull()?.workoutId)
                ) { evidence, answeredAt, strongest ->
                    FtpTrend(points, FtpAssessment.evaluate(points, evidence,
                        System.currentTimeMillis(), answeredAt ?: 0L, strongest))
                }
            }
        }

    /**
     * The selected rider's last 30 days by zone (21.4.3).
     *
     * A guest gets an empty one for [ridingHistory]'s reason: a guest's rides
     * are filed against nobody, so there is no month of theirs to divide up.
     */
    private val ridingIntensity = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            if (profileId == null) flowOf(RidingIntensity())
            else workoutRepository.observeRidingIntensity(profileId)
        }

    /** The selected rider's weeks (16.3.2, 16.3.5), for the same card-then-screen pair. */
    private val ridingHistory = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            // A guest's ride is not filed against anybody, so there is no
            // "their riding" to draw — the same reason the FTP trend is empty.
            if (profileId == null) flowOf(RidingHistory())
            else workoutRepository.observeRidingHistory(profileId)
        }

    /**
     * What the rider has ridden, for the class the dashboard offers (22.8.6).
     *
     * A guest gets `RiderRides()` rather than nothing, and that is the
     * interesting case: with no history the rule returns its first-ride
     * suggestion, so a guest — and a brand-new profile — still gets an answer to
     * *what should I ride*. It is the rider who most needs one.
     */
    private val riderRides = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            if (profileId == null) flowOf(RiderRides())
            else workoutRepository.observeRiderRides(profileId)
        }

    private data class CloudActivity(
        val items: List<com.pelonot.domain.social.HouseholdActivity> = emptyList(),
        val state: SocialFeedState = SocialFeedState.Offline
    )

    private val socialRefresh = MutableStateFlow(0)
    private val kudosPending = MutableStateFlow<String?>(null)
    private val socialError = MutableStateFlow<String?>(null)

    /** Watch account attachment as well as the selected id: signing in keeps that id. */
    private val cloudIdentity = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            if (profileId == null) flowOf(null) else userRepository.observeUser(profileId)
                .map { user -> user?.authUserId?.let { profileId to it } }
        }.distinctUntilChanged()

    private val cloudActivity = combine(cloudIdentity, socialRefresh) { identity, refresh ->
        identity to refresh
    }.flatMapLatest { (identity, _) ->
        if (identity == null) flowOf(CloudActivity()) else flow {
            emit(CloudActivity(state = SocialFeedState.Loading))
            val result = syncRepository.activityFeed(identity.first)
            emit(when (result) {
                is SyncOutcome.Success -> CloudActivity(
                    result.value
                        .asSequence()
                        .filterNot { it.isYou }
                        .mapNotNull { row ->
                            row.recordedAt.fromIso8601()?.let { at ->
                                com.pelonot.domain.social.HouseholdActivity(
                                    localUserId = null,
                                    name = row.name,
                                    avatar = Avatar.defaultFor(row.accountId.hashCode()),
                                    classTitle = row.title ?: row.classTitle,
                                    completedAt = at,
                                    event = null,
                                    cloudWorkoutId = row.workoutId,
                                    cloudAccountId = row.accountId,
                                    kudosCount = row.kudosCount,
                                    youGaveKudos = row.youGaveKudos
                                )
                            }
                        }
                        .toList(),
                    SocialFeedState.Ready
                )
                SyncOutcome.Disabled -> CloudActivity()
                is SyncOutcome.Failed, is SyncOutcome.Rejected ->
                    CloudActivity(state = SocialFeedState.Unavailable)
            })
        }
    }

    fun refreshSocialActivity() {
        socialError.value = null
        socialRefresh.value += 1
    }

    fun toggleKudos(workoutId: String, give: Boolean) {
        val profileId = uiState.value.selectedProfile?.localUserId ?: return
        if (kudosPending.value != null) return
        kudosPending.value = workoutId
        socialError.value = null
        viewModelScope.launch {
            try {
                when (syncRepository.setKudos(profileId, workoutId, give)) {
                    is SyncOutcome.Success -> refreshSocialActivity()
                    else -> socialError.value = "Couldn't update kudos. Try again."
                }
            } finally {
                kudosPending.value = null
            }
        }
    }

    private data class SocialPresentation(
        val feed: CloudActivity,
        val pendingId: String?,
        val error: String?
    )

    private val socialPresentation = combine(cloudActivity, kudosPending, socialError) { feed, pending, error ->
        SocialPresentation(feed, pending, if (feed.state == SocialFeedState.Offline) null else error)
    }

    private data class ActivitySources(
        val household: List<HouseholdRider>,
        val entries: List<com.pelonot.domain.social.HouseholdActivity>,
        val social: SocialPresentation
    )

    /**
     * How many rides have been recorded since the last backup — or since the
     * last "not now", whichever is later (23.3.1) — and how many of those
     * nothing else holds a copy of (23.3.1a).
     *
     * Counted across the whole tablet rather than for the selected profile,
     * because the backup file is the whole database: a housemate's rides and a
     * guest's ride are equally in it and equally lost without it. **Both counts
     * travel together and neither is derived from the other**, because the
     * difference between them is what lets the card say an account holds the
     * rest — a claim it must not make from a sign-in flag, since a rider can be
     * signed in with nothing uploaded yet.
     */
    private val backupReminder = settingsRepository.settings
        .map { it.backupMarkAtMs to it.hasEverBackedUp }
        .distinctUntilChanged()
        .flatMapLatest { (markedAt, everBackedUp) ->
            val since = markedAt ?: 0L
            combine(
                workoutRepository.observeCompletedSince(since),
                workoutRepository.observeOnTabletOnlySince(since)
            ) { all, onTabletOnly ->
                BackupReminder(
                    ridesSinceMark = all,
                    ridesOnTabletOnly = onTabletOnly,
                    hasEverBackedUp = everBackedUp
                )
            }
        }

    /**
     * What this rider has been told about themselves (27.4.1).
     *
     * A guest gets an empty list rather than everybody's, which is the same
     * fact three flows above already turn on: a guest's rides are filed against
     * nobody, so there is no record of theirs to keep.
     *
     * **Not gated on the switch here.** The rows exist or they do not — the
     * switch decides whether anything new is ever written (27.4.2) — and a flow
     * that emptied itself when the rider turned alerts off would take their
     * history away rather than stop grading them.
     */
    private val riderAlerts = settingsRepository.selectedProfileId
        .flatMapLatest { profileId ->
            if (profileId == null) flowOf(emptyList())
            else alertRepository.observeFor(profileId)
        }

    /**
     * The flows about the rider's own riding, travelling together for the same
     * reason [rideStatus] is a pair: the typed `combine` overload stops at five
     * and [dashboard] is already at it.
     */
    private val riderIdentity = combine(
        workoutRepository.observeRiderLevels(),
        userRepository.observeFtpVerification()
    ) { levels, verified -> levels to verified }

    private val riding = combine(
        ridingHistory,
        ridingIntensity,
        riderRides,
        riderIdentity,
        riderAlerts
    ) { history, intensity, rides, (levels, verified), alerts ->
        RiderState(history, intensity, rides, levels, verified, alerts)
    }

    /** [riding]'s three flows, named rather than nested in a `Pair` (see [DashboardState]). */
    private data class RiderState(
        val ridingHistory: RidingHistory,
        val ridingIntensity: RidingIntensity,
        val riderRides: RiderRides,
        /**
         * Every profile's level (26.4), keyed by profile — **one map for three
         * surfaces**: the greeting, the household panel and the profile
         * selector. A per-profile query beside it would be a second answer to
         * the same question, and two answers is how two screens on one tablet
         * come to show a rider two different numbers.
         */
        val riderLevels: Map<Int, RiderLevel>,
        val riderFtpVerified: Map<Int, Boolean>,
        /** Everything this rider has been told about themselves (27.4.1). */
        val alerts: List<StoredAlert>
    )

    private val dashboard = combine(
        dashboardStats,
        combine(
            workoutRepository.observeHousehold(),
            workoutRepository.observeHouseholdActivity(),
            socialPresentation,
            userRepository.allUsers
        ) { household, local, social, users ->
            val localAccounts = local.mapNotNull { activity ->
                users.firstOrNull { it.localUserId == activity.localUserId }?.authUserId
            }.toSet()
            ActivitySources(
                household,
                mergeHouseholdActivity(local, social.feed.items, localAccounts),
                social
            )
        },
        ftpTrend,
        backupReminder,
        riding
    ) { stats, activity, ftp, backup, rider ->
        DashboardState(
            stats,
            activity.household,
            activity.entries,
            activity.social.feed.state,
            activity.social.pendingId,
            activity.social.error,
            ftp,
            backup,
            rider.ridingHistory,
            rider.ridingIntensity,
            rider.riderRides,
            rider.riderLevels,
            rider.riderFtpVerified,
            rider.alerts
        )
    }

    /**
     * *Ride this*, and the first-run row underneath it, computed away from the
     * state combine (8.16.4).
     *
     * **It is a function of the class library and this rider's rides, and of no
     * preference at all** — so a theme tap, a units toggle or a frame of the
     * opacity drag has no business recomputing it, and until this item every
     * one of them did. Measured on the tablet AVD: **one three-second drag of
     * the opacity slider ran the state combine 176 times**, 29.9 ms of main
     * thread between them, each pass mapping all 72 classes to
     * `toSuggestable()` before choosing one. Small on a fast emulator, and the
     * bike's tablet is not one.
     *
     * 22.9.4's own reason for computing it inside the state — *"a third flow
     * that re-derives one of them is a second answer to the same question"* —
     * is honoured rather than overturned: this re-derives nothing, it reads
     * [dashboard]'s own `riderRides` and the same library the state carries.
     */
    private val recommendation = combine(
        classRepository.allPlans,
        dashboard
    ) { classes, dash ->
        val suggested = ClassToRide.suggest(
            library = classes.map { it.toSuggestable() },
            rides = dash.riderRides,
            // Read once, at the moment the suggestion is built. The rule's
            // only use of the clock is "did they ride hard in the last day",
            // and that must not change under a rider looking at the card.
            nowMs = System.currentTimeMillis()
        )
        Recommendation(
            suggestion = suggested,
            // The shape of the class the line above named, resolved from that
            // suggestion's own id so the two can never describe different
            // classes (22.9.4).
            suggestionProfile = suggested?.let { s ->
                classes.firstOrNull { it.id == s.classId }
                    ?.let { ClassProfile.of(it.intervals) }
            },
            // 22.9.5, and the condition is the same one that decides the
            // honest-empty branch on the dashboard: nothing ridden. Computing
            // it for a rider with history would be work whose only consumer
            // is a branch they never take.
            startingPoints = if (dash.riderRides.recent.isEmpty()) {
                ClassToRide.startingPoints(
                    library = classes.map { it.toSuggestable() },
                    exclude = null
                ).mapNotNull { starter ->
                    classes.firstOrNull { it.id == starter.id }?.let { plan ->
                        StartingPoint(
                            classId = starter.id,
                            title = starter.title,
                            category = starter.category,
                            durationSec = starter.durationSec,
                            profile = ClassProfile.of(plan.intervals)
                        )
                    }
                }
            } else {
                emptyList()
            }
        )
    }

    /** What [recommendation] works out, travelling as one thing. */
    private data class Recommendation(
        val suggestion: ClassSuggestion?,
        val suggestionProfile: ClassProfile?,
        val startingPoints: List<StartingPoint>
    )

    /**
     * The dashboard-shaped flows, travelling together for the same reason
     * [rideStatus] does: the typed `combine` overload stops at five, and one
     * screen reads all of these. A named class rather than a `Triple` now there
     * are four of them — nesting a `Pair` inside a `Triple` to keep counting is
     * where a destructuring bug goes to hide.
     */
    private data class DashboardState(
        val stats: DashboardStats,
        val household: List<HouseholdRider>,
        val householdActivity: List<com.pelonot.domain.social.HouseholdActivity>,
        val socialFeedState: SocialFeedState,
        val kudosPendingId: String?,
        val socialError: String?,
        val ftpTrend: FtpTrend,
        val backupReminder: BackupReminder,
        val ridingHistory: RidingHistory,
        val ridingIntensity: RidingIntensity,
        val riderRides: RiderRides,
        val riderLevels: Map<Int, RiderLevel>,
        val riderFtpVerified: Map<Int, Boolean>,
        val alerts: List<StoredAlert>
    )

    private val library = combine(
        classRepository.allPlans,
        settingsRepository.selectedProfileId.flatMapLatest { workoutRepository.observeClassRecords(it) }
    ) { plans, records -> plans to records }

    val uiState: StateFlow<AppUiState> = combine(
        settingsRepository.settings,
        userRepository.allUsers,
        library,
        combine(dashboard, recommendation) { dash, rec -> dash to rec },
        rideStatus
    ) { settings, profiles, (classes, records), (dashboard, recommendation), runtime ->
        AppUiState(
            settings = settings,
            profiles = profiles,
            classes = classes,
            classRecords = records,
            dashboardStats = dashboard.stats,
            householdRecent = dashboard.household,
            householdActivity = dashboard.householdActivity,
            socialFeedState = dashboard.socialFeedState,
            kudosPendingId = dashboard.kudosPendingId,
            socialError = dashboard.socialError,
            ftpTrend = dashboard.ftpTrend,
            backupReminder = dashboard.backupReminder,
            ridingHistory = dashboard.ridingHistory,
            ridingIntensity = dashboard.ridingIntensity,
            riderLevels = dashboard.riderLevels,
            riderFtpVerified = dashboard.riderFtpVerified,
            alerts = dashboard.alerts,
            suggestion = recommendation.suggestion,
            suggestionProfile = recommendation.suggestionProfile,
            startingPoints = recommendation.startingPoints,
            isLoading = false,
            recoverableWorkout = runtime.recoverable,
            activeRide = runtime.active,
            // 30.4.4: nothing may be asked mid-ride, so the offer is withheld
            // rather than merely left unshown — a screen reaching into the
            // state directly must see the same "no" a dialog would.
            updateOffer = if (runtime.active == null) runtime.updateOffer else null,
            accountState = runtime.accountState
        )
    }.stateIn(
        scope = viewModelScope,
        // Keeps the state alive briefly across configuration changes so a
        // rotation does not re-query the database.
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
        initialValue = AppUiState()
    )

    /**
     * The household's board for one class (24.1.2).
     *
     * Fetched on demand rather than carried in [AppUiState]: it belongs to
     * whichever class is on screen, not to the app, and the state combine is
     * already at the width of its typed overload.
     */
    /**
     * The board for one class: everyone on this bike, plus everyone registered
     * (PLAN 24.1, 18.5).
     *
     * The cloud half is a lambda the repository calls, so the repository can
     * stay free of the network and the gate stays where it belongs. A rider
     * with no account, or no wifi, gets the household board and no delay worth
     * noticing — `SyncOutcome.Disabled` returns without a request.
     */
    /**
     * The rider's own rides of one length (24.5).
     *
     * Read here rather than held on [AppUiState] for [householdLeaderboard]'s
     * reason: it belongs to the class on screen, not to the app. **No cloud
     * half**, unlike the board above — these are the rider's own rides and the
     * tablet has all of them it is going to have; a second bike's copy of the
     * same ride would put the same occasion on the board twice.
     */
    suspend fun ridesOfThisLength(classDurationSec: Int, youId: Int?): RidesOfThisLength =
        workoutRepository.ridesOfThisLength(
            userId = youId,
            classDurationSec = classDurationSec
        )

    fun householdLeaderboard(classId: String, youId: Int?): Flow<ClassBoardLoad> =
        workoutRepository.classLeaderboard(
            classId = classId,
            youId = youId,
            yourAccountId = ServiceLocator.authRepository.currentAccountId(),
            cloudStandings = {
                when (val result = syncRepository.classLeaderboard(classId, youId)) {
                    is SyncOutcome.Success -> CloudStandings(result.value.map { row ->
                        ClassLeaderboard.Standing(
                            // A cloud rider has no local profile, and saying so
                            // with null is what lets the merge in
                            // `ClassLeaderboard.of` recognise the overlap.
                            localUserId = null,
                            accountId = row.accountId,
                            name = row.name,
                            outputKj = row.outputKj,
                            weightKg = row.weightKg,
                            source = ClassLeaderboard.Source.Cloud
                        )
                    }, CloudBoardState.Ready)
                    SyncOutcome.Disabled -> CloudStandings(state = CloudBoardState.Offline)
                    is SyncOutcome.Failed, is SyncOutcome.Rejected ->
                        CloudStandings(state = CloudBoardState.Unavailable)
                }
            }
        )

    /**
     * Rides of this class that can be raced live (24.3.3).
     *
     * Household only, and never the cloud: a ghost needs the rival's
     * second-by-second series, which only exists on this tablet for a ride
     * recorded on it. That is the same reason 24.3.1's chart comparison is
     * household-only, and it is not a gap to be filled later without saying
     * so — 18.12 is where the network's version of this belongs.
     */
    suspend fun classRivals(classId: String, youId: Int?): List<ClassRival> =
        workoutRepository.rivalsForClass(classId, youId)

    /**
     * One tap is one write (7.10.3). Every field the screen collected goes into
     * a single [UserEntity] and a single `save`, rather than a create followed
     * by three updates — which is the shape that let Settings' `setFtp` and
     * `setWeight` eat each other's field off one press of Save.
     */
    fun createProfile(profile: NewProfile, onCreated: (Int) -> Unit) {
        viewModelScope.launch {
            val saved = userRepository.save(
                UserEntity(
                    name = profile.name.trim(),
                    weightKg = profile.weightKg ?: DEFAULT_WEIGHT_KG,
                    ftpWatts = profile.ftpWatts,
                    birthDate = profile.birthDate,
                    fitnessLevel = profile.fitnessLevel?.id,
                    // Null when the rider walked past the face step without
                    // touching it (20.6.2). `Avatar.defaultFor` answers for
                    // them from the row id at read time, and the column keeps
                    // saying *never chose* — the distinction 20.2.2 exists for.
                    avatar = profile.avatar?.store()
                ),
                // 20.3.4: an estimate is not a claim the rider made, and the
                // funnel is where that distinction gets recorded.
                ftpSource = profile.ftpSource
            )
            settingsRepository.setLastProfileId(saved.localUserId)
            onCreated(saved.localUserId)
        }
    }

    fun selectProfile(userId: Int?) {
        viewModelScope.launch { settingsRepository.setLastProfileId(userId) }
    }

    /**
     * Renames a rider and sets their face, from the profile selector (20.1.5,
     * 20.2.3).
     *
     * **One call, because one tap of Save is one write.** Firing a rename and
     * an avatar change separately is precisely 7.9's defect — two coroutines
     * doing read-modify-write on one row, the second carrying a stale copy of
     * the field the first had just changed — and the reason it is worth naming
     * here is that the two look like independent edits from the dialog's side.
     */
    fun saveProfileIdentity(userId: Int, name: String, avatar: Avatar) {
        viewModelScope.launch { userRepository.updateIdentity(userId, name, avatar) }
    }

    /**
     * Removes a rider. Their rides survive as unattributed —
     * `workouts.user_id` is `ON DELETE SET NULL` — which the dialog that leads
     * here says out loud.
     */
    fun deleteProfile(userId: Int) {
        viewModelScope.launch {
            userRepository.delete(userId)
            // A selected profile that no longer exists would leave the
            // dashboard greeting a rider who has been removed.
            if (settingsRepository.settings.first().lastProfileId == userId) {
                settingsRepository.setLastProfileId(null)
            }
        }
    }

    /**
     * Keeps an interrupted ride, rebuilding its totals from the samples that
     * were written before the process died.
     */
    fun recoverWorkout(onRecovered: (String) -> Unit) {
        val workoutId = _recoverableWorkout.value?.workout?.id ?: return
        viewModelScope.launch {
            val recovered = workoutRepository.recoverWorkout(workoutId)
            // Re-query rather than clearing: a device that has crashed twice has
            // two orphaned rides, and answering for one should not silently
            // abandon the other.
            refreshRecoverableWorkout()
            if (recovered != null) onRecovered(recovered.id)
        }
    }

    /**
     * Carries on riding the interrupted ride (8.3d).
     *
     * The prompt is dismissed here rather than after the service has confirmed,
     * because the service's own answer arrives asynchronously and a dialog that
     * outlives the tap it answered is worse than one that closes optimistically:
     * the ride the rider has just chosen to resume is excluded from the recovery
     * query the moment `RideInProgress` knows about it (8.3d.4), so re-querying
     * would race that and could offer the same ride back.
     */
    fun resumeWorkout(onResuming: (String) -> Unit) {
        val interrupted = _recoverableWorkout.value ?: return
        // The dialog may have been left open past the half-hour window.
        // Refresh its choices before navigating; the service refuses stale
        // resumes, which would otherwise leave an empty ride screen behind.
        val current = interrupted.copy(interruption = interrupted.interruption?.let {
            RideInterruption.between(
                interrupted.workout.timestamp,
                it.lastRecordedSec,
                System.currentTimeMillis()
            )
        })
        if (current.canResume) {
            _recoverableWorkout.value = null
            onResuming(current.workout.id)
        } else {
            _recoverableWorkout.value = current
        }
    }

    fun discardRecoverableWorkout() {
        viewModelScope.launch {
            workoutRepository.clearRecoverableWorkouts()
            _recoverableWorkout.value = null
        }
    }


    suspend fun applyFtpAssessment(expected: FtpAssessment): String {
        if (RideInProgress.active.value != null) return "Finish your ride before changing FTP."
        val profileId = settingsRepository.settings.first().lastProfileId
            ?: return "Choose a rider first."
        val points = userRepository.observeFtpHistory(profileId).first().map {
            FtpPoint(it.ftpWatts, it.changedAt, it.source, it.workoutId)
        }
        val fresh = FtpAssessment.evaluate(points,
            workoutRepository.observeFtpEvidence(profileId).first(), System.currentTimeMillis(),
            workoutRepository.observeFtpAnswerAt(profileId).first() ?: 0L,
            workoutRepository.observeStrongestFtpEvidence(profileId,
                points.lastOrNull()?.atEpochMs ?: 0L, points.lastOrNull()?.workoutId).first())
        if (fresh != expected || fresh.suggestedWatts == null) {
            return "Your evidence has changed. Review the latest assessment."
        }
        if (RideInProgress.active.value != null) return "Finish your ride before changing FTP."
        return try {
            val updated = userRepository.applyReviewedFtp(profileId, fresh.currentWatts,
                points.last().atEpochMs, fresh.suggestedWatts,
                if (fresh.isReduction) FtpChangeSource.AutoReduction else FtpChangeSource.AutoBreakthrough,
                fresh.evidenceRideId)
            if (updated) "FTP updated to ${fresh.suggestedWatts} W."
            else "Your setting has changed. Review the latest assessment."
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            "Could not update FTP. Please try again."
        }
    }

    /**
     * Puts back the value an auto-FTP change replaced (7.10.4).
     *
     * **Appends a row rather than erasing one.** The app moving somebody's FTP
     * by itself is the app editing their own record, and an undo that deleted
     * the row would be a second edit covering the first — leaving a history
     * that says nothing ever happened, which is exactly the state 7.9 exists to
     * make impossible.
     *
     * It carries no `workoutId`: the ride caused the change being undone, not
     * this one, and pointing at it would read as "this ride said 215".
     */
    fun revertFtpChange(toWatts: Int) {
        viewModelScope.launch {
            val profileId = settingsRepository.settings.first().lastProfileId ?: return@launch
            userRepository.updateFtp(
                userId = profileId,
                ftpWatts = toWatts,
                source = FtpChangeSource.AutoBreakthroughReverted
            )
        }
    }

    /**
     * "Not now" (23.3.1). Moves the line to today, so the rides already
     * recorded stop asking and the next ten earn the next reminder.
     *
     * It does not claim a backup happened, so a rider who has never made one is
     * still told so next time.
     */
    fun snoozeBackupReminder() {
        viewModelScope.launch { settingsRepository.snoozeBackupReminder() }
    }

    /**
     * "Don't ask me again" on the dashboard's account offer (15.8.4).
     *
     * Per profile — [UserRepository.dismissAccountOffer] — unlike
     * [snoozeBackupReminder], which is a device-wide mark. A household bike
     * has several riders and one of them dismissing this must not silence it
     * for the others.
     */
    fun dismissAccountOffer() {
        viewModelScope.launch {
            val profileId = settingsRepository.settings.first().lastProfileId ?: return@launch
            userRepository.dismissAccountOffer(profileId)
        }
    }

    companion object {
        private const val STOP_TIMEOUT_MS = 5_000L
        private const val DEFAULT_WEIGHT_KG = 70.0

        val Factory = viewModelFactory {
            AppViewModel(
                settingsRepository = ServiceLocator.settingsRepository,
                userRepository = ServiceLocator.userRepository,
                classRepository = ServiceLocator.classRepository,
                workoutRepository = ServiceLocator.workoutRepository,
                alertRepository = ServiceLocator.alertRepository,
                syncRepository = ServiceLocator.syncRepository,
                updateRepository = ServiceLocator.updateRepository,
                updateInstallCoordinator = ServiceLocator.updateInstallCoordinator,
                accountRepository = ServiceLocator.accountRepository
            )
        }
    }
}

/**
 * A class as the suggestion rule sees it (22.8.6).
 *
 * The hardest zone comes straight off the blocks rather than through
 * `ClassProfile`, which builds a whole drawable profile to answer it — this runs
 * over all 72 classes every time the dashboard state is rebuilt, and the rule
 * needs one integer.
 *
 * The mapping lives here rather than beside `ClassPlan` so that nothing in the
 * data layer has to know the rule exists.
 */
/**
 * One of the *somewhere to start* classes on a first-run dashboard (22.9.5).
 *
 * Deliberately not `ClassSuggestion`: that type carries a [ClassSuggestion
 * .Reason], and the reason is the part that has to be true. There is no reason
 * to give here beyond *the library has one this long*, and inventing one — *new
 * to you*, on a screen where every class is — would be a claim made to fill a
 * line.
 */
data class StartingPoint(
    val classId: String,
    val title: String,
    val category: String,
    val durationSec: Int,
    /** The class's own shape, or empty-blocked when its intervals would not
     * decode. Never fetched twice — see `AppUiState.suggestionProfile`. */
    val profile: ClassProfile
) {
    val minutes: Int get() = (durationSec + 30) / 60
}

private fun ClassPlan.toSuggestable() = SuggestableClass(
    id = id,
    title = title,
    category = category,
    durationSec = durationSec,
    hardestZone = intervals.maxOfOrNull { it.powerZoneNumber }
)

/** Small helper so each ViewModel's factory is a single expression. */
inline fun <reified VM : ViewModel> viewModelFactory(
    crossinline create: () -> VM
): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = create() as T
}
