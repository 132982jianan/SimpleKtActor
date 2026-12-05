package game.common.db.model

import kotlinx.serialization.Serializable

@Serializable
data class RecordedAction(val kind: Int, val color: Int, val x: Int = 0, val y: Int = 0)
