package com.streamtube.app.ui.components

import androidx.compose.ui.res.stringResource
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.streamtube.app.R
import com.streamtube.app.ui.LocalActions
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * A screen whose header slides away while scrolling down and comes back on any scroll up,
 * then settles fully shown or hidden, like YouTube's top bar.
 */
@Composable
fun HideOnScrollScaffold(
    header: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(PaddingValues) -> Unit,
) {
    var headerHeight by remember { mutableIntStateOf(0) }
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val target = (offset.value + available.y).coerceIn(-headerHeight.toFloat(), 0f)
                scope.launch { offset.snapTo(target) }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val h = headerHeight.toFloat()
                if (offset.value != 0f && offset.value != -h) {
                    offset.animateTo(if (offset.value < -h / 2) -h else 0f, tween(180))
                }
                return Velocity.Zero
            }
        }
    }
    // Tapping the current tab again scrolls to the top: bring the header back too.
    val reselect = com.streamtube.app.ui.LocalTabReselect.current
    androidx.compose.runtime.LaunchedEffect(reselect) { reselect.collect { offset.animateTo(0f, tween(180)) } }
    val density = LocalDensity.current
    Box(modifier.fillMaxSize().nestedScroll(connection)) {
        val top = with(density) { headerHeight.toDp() }
        content(PaddingValues(top = top))
        Box(
            Modifier.fillMaxWidth()
                .offset { IntOffset(0, offset.value.roundToInt()) }
                .onSizeChanged { headerHeight = it.height }
                .background(MaterialTheme.colorScheme.background)
        ) { header() }
        Box(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.background))
    }
}

@Composable
fun AppLogo(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(RoundedCornerShape(8.dp))
                .background(Brush.linearGradient(listOf(Color(0xFFFF5A5F), Color(0xFFF0307E), Color(0xFF7A3CF5)))),
            contentAlignment = Alignment.Center,
        ) {
            Image(painterResource(R.drawable.ic_logo_mark), null, Modifier.size(20.dp), colorFilter = ColorFilter.tint(Color.White))
        }
        Spacer(Modifier.width(6.dp))
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append("Stream ") }
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary)) { append("Tube") }
            },
            fontSize = 20.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp,
            color = MaterialTheme.colorScheme.onSurface, maxLines = 1,
        )
    }
}

/** Top bar of the four main tabs: logo, search and settings. */
@Composable
fun MainTopBar(extraActions: @Composable RowScope.() -> Unit = {}) {
    val actions = LocalActions.current
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(start = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppLogo()
        Spacer(Modifier.weight(1f))
        extraActions()
        IconButton(onClick = { actions.openSearch() }) { Icon(Icons.Outlined.Search, stringResource(R.string.action_search)) }
        IconButton(onClick = { actions.openSettings() }) { Icon(Icons.Outlined.Settings, stringResource(R.string.action_settings)) }
    }
}

/** Top bar of secondary pages: back arrow, title and actions. */
@Composable
fun BackTopBar(title: String, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    val app = LocalActions.current
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = { app.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.action_back)) }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        actions()
    }
}
