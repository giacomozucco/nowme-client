package chat.schildi.revenge.compose.media

import co.touchlab.kermit.Logger
import coil3.compose.AsyncImagePainter

fun onAsyncImageError(error: AsyncImagePainter.State.Error) {
    Logger.withTag("AsyncImage").d("Image error ${error.result.throwable.javaClass.simpleName}")
}

fun onAsyncImageState(state: AsyncImagePainter.State) {
    if (state is AsyncImagePainter.State.Success) Logger.withTag("AsyncImage").d("Image source=${state.result.dataSource}")
    if (state is AsyncImagePainter.State.Error) {
        onAsyncImageError(state)
    }
}
