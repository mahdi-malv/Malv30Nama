package wtf.mahdi.tv30nama.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import wtf.mahdi.tv30nama.data.model.ImageUrlSelector
import wtf.mahdi.tv30nama.domain.TitleSummary
import wtf.mahdi.tv30nama.domain.TitleType
import wtf.mahdi.tv30nama.ui.images.TvImage
import wtf.mahdi.tv30nama.ui.theme.AppColors

/** Overscan-safe margins for full-width content. */
val ScreenPadding = PaddingValues(horizontal = 48.dp, vertical = 27.dp)
val PosterWidth = 124.dp
val PosterHeight = 186.dp

@Composable
fun PosterCard(
  title: TitleSummary,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  onLongClick: (() -> Unit)? = null,
  /** Replaces the year and the season count. */
  subtitle: String? = null,
  /** 0..1 draws a watch-progress bar. */
  progress: Float? = null,
) {
  val guide = if (subtitle == null) rememberEpisodeGuide(title) else null
  val isSeries = title.type == TitleType.SERIES
  val description = cardDescription(title, guide, subtitle)
  Column(modifier.width(PosterWidth)) {
    Card(
      onClick = onClick,
      onLongClick = onLongClick,
      modifier = Modifier.size(PosterWidth, PosterHeight).semantics { contentDescription = description },
      shape = CardDefaults.shape(RoundedCornerShape(8.dp)),
      scale = CardDefaults.scale(focusedScale = 1.06f),
      border =
        CardDefaults.border(
          focusedBorder = Border(BorderStroke(3.dp, AppColors.Accent), shape = RoundedCornerShape(8.dp))
        ),
      colors = CardDefaults.colors(containerColor = AppColors.SurfaceHigh),
    ) {
      Box(Modifier.fillMaxSize()) {
        TvImage(
          url = ImageUrlSelector.poster(title.images),
          width = PosterWidth,
          height = PosterHeight,
          contentScale = ContentScale.Crop,
        )
        if (isSeries) {
          Icon(
            Icons.Rounded.VideoLibrary,
            contentDescription = null,
            modifier =
              Modifier.align(Alignment.TopStart)
                .padding(6.dp)
                .background(AppColors.Background.copy(alpha = 0.8f), RoundedCornerShape(4.dp))
                .padding(3.dp)
                .size(12.dp),
            tint = AppColors.Text,
          )
        }
        ImdbBadge(title.imdbRating, Modifier.align(Alignment.TopEnd).padding(6.dp), compact = true)
        if (progress != null) {
          Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().height(5.dp).drawBehind {
              drawRect(Color.Black.copy(alpha = 0.7f))
              drawRect(AppColors.Accent, size = Size(size.width * progress.coerceIn(0f, 1f), size.height))
            }
          )
        }
      }
    }
    Text(
      title.title,
      modifier = Modifier.padding(top = 10.dp),
      style = MaterialTheme.typography.labelMedium,
      color = AppColors.Text,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    val line = subtitle ?: title.year.orEmpty()
    // A series keeps the line even while it is empty, because the season count can arrive later.
    if (line.isNotBlank() || (isSeries && subtitle == null)) {
      Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          line,
          modifier = Modifier.alignByBaseline(),
          style = MaterialTheme.typography.labelSmall,
          color = AppColors.TextMuted,
          maxLines = 1,
        )
        if (subtitle == null) {
          seasonsLabel(title, guide)?.let {
            Text(
              it,
              modifier = Modifier.alignByBaseline(),
              style = MaterialTheme.typography.labelSmall,
              fontSize = 10.sp,
              color = AppColors.TextMuted,
              maxLines = 1,
            )
          }
        }
      }
    }
  }
}

/** Standard button; [primary] is the single most important action on the screen. */
@Composable
fun AppButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  primary: Boolean = false,
  enabled: Boolean = true,
) {
  Button(
    onClick = onClick,
    modifier = modifier,
    enabled = enabled,
    colors =
      ButtonDefaults.colors(
        containerColor = if (primary) AppColors.Accent else AppColors.SurfaceHigh,
        contentColor = if (primary) AppColors.OnAccent else AppColors.Text,
        focusedContainerColor = AppColors.Text,
        focusedContentColor = AppColors.Background,
      ),
  ) {
    Text(text, maxLines = 1)
  }
}

/** Selectable pill for tabs, filters and settings choices. */
@Composable
fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
  Button(
    onClick = onClick,
    modifier = modifier.semantics { this.selected = selected },
    colors =
      ButtonDefaults.colors(
        containerColor = if (selected) AppColors.Accent.copy(alpha = 0.22f) else AppColors.Surface,
        contentColor = if (selected) AppColors.Accent else AppColors.TextMuted,
        focusedContainerColor = AppColors.Text,
        focusedContentColor = AppColors.Background,
      ),
  ) {
    Text(text, maxLines = 1)
  }
}

@Composable
fun AppTextField(
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  modifier: Modifier = Modifier,
  visualTransformation: VisualTransformation = VisualTransformation.None,
  keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
  keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
  val interaction = remember { MutableInteractionSource() }
  val focused by interaction.collectIsFocusedAsState()
  val shape = RoundedCornerShape(8.dp)
  BasicTextField(
    value = value,
    onValueChange = onValueChange,
    modifier = modifier.semantics { contentDescription = placeholder },
    singleLine = true,
    textStyle = MaterialTheme.typography.bodyLarge.copy(color = AppColors.Text),
    cursorBrush = SolidColor(AppColors.Accent),
    visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions,
    keyboardActions = keyboardActions,
    interactionSource = interaction,
    decorationBox = { field ->
      Box(
        Modifier.background(AppColors.Surface, shape)
          .border(2.dp, if (focused) AppColors.Accent else AppColors.SurfaceHigh, shape)
          .padding(horizontal = 16.dp, vertical = 11.dp)
      ) {
        if (value.isEmpty()) {
          Text(placeholder, color = AppColors.TextMuted, style = MaterialTheme.typography.bodyLarge)
        }
        field()
      }
    },
  )
}

/** Steps eight times a second instead of animating every frame, to keep low-end GPUs idle. */
@Composable
fun Spinner(modifier: Modifier = Modifier) {
  var step by remember { mutableIntStateOf(0) }
  LaunchedEffect(Unit) {
    while (true) {
      delay(125)
      step = (step + 1) % 8
    }
  }
  Box(
    modifier.size(40.dp).semantics { contentDescription = "Loading" }.drawBehind {
      val stroke = 4.dp.toPx()
      drawArc(
        AppColors.Accent,
        startAngle = step * 45f,
        sweepAngle = 270f,
        useCenter = false,
        topLeft = Offset(stroke / 2, stroke / 2),
        size = Size(size.width - stroke, size.height - stroke),
        style = Stroke(stroke, cap = StrokeCap.Round),
      )
    }
  )
}

@Composable
fun LoadingState(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
}

/** Centered message with an optional action; used for both errors and empty states. */
@Composable
fun MessageState(
  message: String,
  modifier: Modifier = Modifier,
  actionLabel: String? = null,
  onAction: () -> Unit = {},
) {
  Column(
    modifier.fillMaxSize().padding(ScreenPadding),
    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      message,
      modifier = Modifier.width(520.dp),
      style = MaterialTheme.typography.bodyLarge,
      color = AppColors.Text,
      textAlign = TextAlign.Center,
    )
    if (actionLabel != null) AppButton(actionLabel, onAction, primary = true)
  }
}
