package chat.schildi.revenge.compose.destination.conversation

import androidx.compose.ui.draganddrop.DragAndDropEvent

expect fun DragAndDropEvent.hasDroppedFiles(): Boolean
expect fun DragAndDropEvent.droppedFiles(): List<String>
fun DragAndDropEvent.firstDroppedFile(): String? = droppedFiles().firstOrNull()
