package com.bbpillow.haku

import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.Modifier
import com.bbpillow.haku.surface.goal.GoalSetupScreen
import com.bbpillow.haku.surface.goal.GoalsScreen
import com.bbpillow.haku.surface.goal.WeekReviewScreen
import com.bbpillow.haku.surface.soon.KeepScreen
import com.bbpillow.haku.surface.soon.SecretScreen
import com.bbpillow.haku.surface.soon.ShareNoteScreen
import com.bbpillow.haku.surface.soon.SoonPage
import com.bbpillow.haku.surface.soon.SoonScreen
import com.bbpillow.haku.surface.soon.TalkScreen
import com.bbpillow.haku.surface.soon.VoiceDiaryScreen

/** Screens whose features have no code yet: drawings on sample data. They take no [AppGraph], so they cannot reach real data. */
internal const val SOON_LIST = "LIST"
internal const val SOON_GOAL_SETUP = "GOAL_SETUP"

/** [path] = the screens opened so far, the last one is shown; back drops it. */
@Composable
internal fun SoonHost(path: List<String>, onPath: (List<String>) -> Unit, contentPadding: PaddingValues) {
  val back = { onPath(path.dropLast(1)) }
  val open = { page: String -> onPath(path + page) }
  val m = Modifier
  when (path.last()) {
    SOON_GOAL_SETUP -> GoalSetupScreen(onBack = back, onDone = back, modifier = m, contentPadding = contentPadding)
    SoonPage.GOALS.name -> GoalsScreen(
      onBack = back, onOpenSetup = { open(SOON_GOAL_SETUP) }, onOpenWeekReview = { open(SoonPage.WEEK_REVIEW.name) }, modifier = m, contentPadding = contentPadding,
    )
    SoonPage.WEEK_REVIEW.name -> WeekReviewScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    SoonPage.TALK.name -> TalkScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    SoonPage.SHARE_NOTE.name -> ShareNoteScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    SoonPage.VOICE_DIARY.name -> VoiceDiaryScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    SoonPage.SECRET.name -> SecretScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    SoonPage.KEEP.name -> KeepScreen(onBack = back, modifier = m, contentPadding = contentPadding)
    else -> SoonScreen(onBack = back, onOpen = { open(it.name) }, modifier = m, contentPadding = contentPadding)
  }
}
