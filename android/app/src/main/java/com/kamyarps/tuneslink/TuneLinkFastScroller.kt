package com.kamyarps.tuneslink

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import java.text.NumberFormat
import kotlin.math.roundToInt

/** Lists shorter than this scroll comfortably by hand and get no fast scroller. */
internal const val FAST_SCROLL_MIN_ROWS = 50

/** How wide the fast scroller is; a list leaves this much room at its end for it. */
internal val FastScrollerWidth: Dp = 28.dp

/**
 * How often a position drag moves the list while the finger is down. A row outside the loaded
 * window costs a page request, so the list follows at most this often, and lands where the finger
 * stops or lifts.
 */
internal const val FAST_SCROLL_LIVE_INTERVAL_MS = 100L

private val LetterSlot = 16.dp
private val ThumbHeight = 44.dp

internal fun showsFastScroller(total: Int): Boolean = total >= FAST_SCROLL_MIN_ROWS

/** The section a touch at [fraction] of the scroller's height is over. */
internal fun fastScrollSectionAt(fraction: Float, sections: Int): Int =
    (fraction.coerceIn(0f, 1f) * sections).toInt().coerceIn(0, (sections - 1).coerceAtLeast(0))

/** The row a touch at [fraction] of the scroller's height stands for in a list of [total]. */
internal fun fastScrollOffsetAt(fraction: Float, total: Int): Int =
    (fraction.coerceIn(0f, 1f) * (total - 1).coerceAtLeast(0)).roundToInt()

/** The section the row at [offset] is in: the last one starting at or before it. */
internal fun sectionIndexAt(sections: List<LibrarySectionUiState>, offset: Int): Int {
    var low = 0
    var high = sections.lastIndex
    var found = 0
    while (low <= high) {
        val middle = (low + high) ushr 1
        if (sections[middle].offset <= offset) {
            found = middle
            low = middle + 1
        } else {
            high = middle - 1
        }
    }
    return found
}

/**
 * The labels shown when only [slots] fit: every section while they fit, otherwise evenly spaced
 * ones with a dot standing for those skipped between them. A touch still reaches every section.
 */
internal fun fastScrollLabels(sections: List<LibrarySectionUiState>, slots: Int): List<String> {
    if (sections.size <= slots) return sections.map { it.label }
    // Alternate letters and dots, starting and ending on a letter: shown = (slots + 1) / 2.
    val shown = ((slots + 1) / 2).coerceAtLeast(2)
    return buildList {
        repeat(shown) { index ->
            if (index > 0) add("•")
            val section = (index.toLong() * sections.lastIndex / (shown - 1)).toInt()
            add(sections[section].label)
        }
    }
}

/**
 * Scrolls a long windowed list straight to a position. With [sections] it is a letter index; a
 * list without them (songs, which are in library order) gets a thumb for its position. Either way
 * the list follows the finger, and a bubble says where it is: the letter, or the row number.
 * [position] is the absolute offset of the first row on screen.
 *
 * Only the narrow strip at the end takes touches; the letter shown while dragging is drawn over
 * the list without blocking it. TalkBack sees an adjustable control, not a button per letter.
 */
@Composable
internal fun LibraryFastScroller(
    total: Int,
    sections: List<LibrarySectionUiState>,
    position: Int,
    onJump: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!showsFastScroller(total)) return
    val haptics = LocalHapticFeedback.current
    val jump by rememberUpdatedState(onJump)
    val lettered = sections.size >= 2
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var dragSection by remember { mutableIntStateOf(-1) }
    // The row a position drag is over, and the last one the list was sent to.
    var dragOffset by remember { mutableIntStateOf(-1) }
    var jumpedOffset by remember { mutableIntStateOf(-1) }
    val numbers = remember { NumberFormat.getIntegerInstance() }
    val currentSection = if (lettered) {
        if (dragging && dragSection >= 0) dragSection else sectionIndexAt(sections, position)
    } else -1
    val indexLabel = stringResource(R.string.fast_scroll_index)
    val positionLabel = stringResource(R.string.fast_scroll_position)
    val positionState = stringResource(R.string.fast_scroll_position_state,
        (position + 1).coerceIn(1, total), total)

    // Follows a position drag at most every FAST_SCROLL_LIVE_INTERVAL_MS, always ending on the
    // latest row: the flow keeps only the newest value while a jump's interval runs.
    LaunchedEffect(lettered) {
        if (lettered) return@LaunchedEffect
        snapshotFlow { dragOffset }
            .filter { it >= 0 }
            .conflate()
            .collect { offset ->
                if (offset != jumpedOffset) {
                    jumpedOffset = offset
                    jump(offset)
                    delay(FAST_SCROLL_LIVE_INTERVAL_MS)
                }
            }
    }

    Box(modifier.fillMaxSize()) {
        if (dragging && lettered && dragSection >= 0) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(72.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(TunesLinkTheme.colors.raisedSurface),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    sections[dragSection].label,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = TunesLinkTheme.colors.primaryText,
                )
            }
        }
        if (dragging && !lettered && dragOffset >= 0) {
            Column(
                Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(20.dp))
                    .background(TunesLinkTheme.colors.raisedSurface)
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    numbers.format(dragOffset + 1),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = TunesLinkTheme.colors.primaryText,
                )
                Text(
                    stringResource(R.string.fast_scroll_position_of, numbers.format(total)),
                    style = MaterialTheme.typography.bodySmall,
                    color = TunesLinkTheme.colors.secondaryText,
                )
            }
        }
        BoxWithConstraints(
            Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(FastScrollerWidth)
                .padding(vertical = 8.dp)
                .semantics {
                    if (lettered) {
                        contentDescription = indexLabel
                        stateDescription = sections[currentSection].label
                        progressBarRangeInfo = ProgressBarRangeInfo(currentSection.toFloat(),
                            0f..sections.lastIndex.toFloat(), (sections.size - 2).coerceAtLeast(0))
                        setProgress { value ->
                            val index = value.roundToInt().coerceIn(0, sections.lastIndex)
                            jump(sections[index].offset)
                            true
                        }
                    } else {
                        contentDescription = positionLabel
                        stateDescription = positionState
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            position.coerceIn(0, total - 1).toFloat(), 0f..(total - 1).toFloat())
                        setProgress { value ->
                            jump(value.roundToInt().coerceIn(0, total - 1))
                            true
                        }
                    }
                }
                .pointerInput(sections, total) {
                    fun fractionOf(y: Float) = if (size.height == 0) 0f else (y / size.height).coerceIn(0f, 1f)
                    fun touch(y: Float) {
                        dragFraction = fractionOf(y)
                        if (!lettered) {
                            dragOffset = fastScrollOffsetAt(dragFraction, total)
                            return
                        }
                        val section = fastScrollSectionAt(dragFraction, sections.size)
                        if (section == dragSection) return
                        dragSection = section
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        jump(sections[section].offset)
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        dragging = true
                        dragSection = -1
                        jumpedOffset = -1
                        touch(down.position.y)
                        var lastY = down.position.y
                        while (true) {
                            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            change.consume()
                            lastY = change.position.y
                            touch(lastY)
                        }
                        if (!lettered) {
                            // Land exactly where the finger lifted, even inside the interval.
                            val offset = fastScrollOffsetAt(fractionOf(lastY), total)
                            if (offset != jumpedOffset) {
                                jumpedOffset = offset
                                jump(offset)
                            }
                        }
                        dragging = false
                        dragSection = -1
                        dragOffset = -1
                    }
                },
        ) {
            if (lettered) {
                val slots = (maxHeight / LetterSlot).toInt().coerceAtLeast(3)
                val labels = remember(sections, slots) { fastScrollLabels(sections, slots) }
                val highlighted = sections[currentSection].label
                Column(
                    Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceEvenly,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    labels.forEach { label ->
                        Text(
                            label,
                            fontSize = 11.sp,
                            lineHeight = 13.sp,
                            textAlign = TextAlign.Center,
                            fontWeight = if (label == highlighted) FontWeight.Bold else FontWeight.Medium,
                            color = if (label == highlighted) {
                                TunesLinkTheme.colors.accentText
                            } else {
                                TunesLinkTheme.colors.secondaryText
                            },
                        )
                    }
                }
            } else {
                val fraction = if (dragging) {
                    dragFraction
                } else {
                    position.coerceIn(0, total - 1).toFloat() / (total - 1).coerceAtLeast(1)
                }
                val travel = (maxHeight - ThumbHeight).coerceAtLeast(0.dp)
                Box(
                    Modifier
                        .align(Alignment.TopCenter)
                        .offset(y = travel * fraction)
                        .size(width = if (dragging) 8.dp else 5.dp, height = ThumbHeight)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (dragging) TunesLinkTheme.colors.accentText
                            else TunesLinkTheme.colors.secondaryText.copy(alpha = 0.6f),
                        ),
                )
            }
        }
    }
}

/**
 * Jumps a windowed list to an absolute offset: scrolls there when the row is loaded, otherwise
 * asks [request] for the rows around it and scrolls once they arrive. [itemIndex] maps a row's
 * place in the window to its lazy item index (headings and progress rows come before it).
 */
@Composable
internal fun rememberLibraryJump(
    identity: Any?,
    cursor: LibraryPageCursor,
    rowCount: Int,
    itemIndex: (Int) -> Int,
    scrollTo: suspend (Int) -> Unit,
    request: (Int) -> Unit,
): (Int) -> Unit {
    val scope = rememberCoroutineScope()
    var pending by remember(identity) { mutableStateOf<PendingJump?>(null) }
    val currentCursor by rememberUpdatedState(cursor)
    val currentCount by rememberUpdatedState(rowCount)
    val currentItemIndex by rememberUpdatedState(itemIndex)
    val currentScroll by rememberUpdatedState(scrollTo)
    val currentRequest by rememberUpdatedState(request)
    LaunchedEffect(pending, cursor, rowCount) {
        val jump = pending ?: return@LaunchedEffect
        val windowIndex = jump.offset - cursor.windowStart
        when {
            windowIndex in 0 until rowCount -> {
                pending = null
                currentScroll(currentItemIndex(windowIndex))
            }
            // The rows did not come: give up rather than jump later, when the user has moved on.
            cursor.error != null -> pending = null
            cursor.isBusy -> if (!jump.seenLoading) pending = jump.copy(seenLoading = true)
            jump.seenLoading -> pending = null
        }
    }
    return remember(identity, scope) {
        { offset ->
            val windowIndex = offset - currentCursor.windowStart
            if (windowIndex in 0 until currentCount) {
                pending = null
                scope.launch { currentScroll(currentItemIndex(windowIndex)) }
            } else {
                pending = PendingJump(offset)
                currentRequest(offset)
            }
        }
    }
}

/** Where a windowed list is, for [LibraryFastScroller], and how to send it somewhere else. */
internal class FastScrollBinding(val position: Int, val jump: (Int) -> Unit)

/**
 * Binds [LibraryFastScroller] to a lazy list or grid whose window rows follow [leading] items.
 * [extraBefore] counts items the list inserts among the rows before the one at a window index
 * (an opened album's songs in the albums grid). [firstVisibleItem] is read in a snapshot.
 */
@Composable
internal fun rememberFastScroll(
    identity: Any?,
    cursor: LibraryPageCursor,
    rowCount: Int,
    leading: Int,
    firstVisibleItem: () -> Int,
    scrollTo: suspend (Int) -> Unit,
    request: (Int) -> Unit,
    extraBefore: (Int) -> Int = { 0 },
): FastScrollBinding {
    val currentFirst by rememberUpdatedState(firstVisibleItem)
    val position by remember(identity, leading, cursor.windowStart, rowCount) {
        derivedStateOf { firstVisibleOffset(currentFirst(), leading, cursor.windowStart, rowCount) }
    }
    val jump = rememberLibraryJump(identity, cursor, rowCount,
        itemIndex = { leading + it + extraBefore(it) }, scrollTo = scrollTo, request = request)
    return FastScrollBinding(position, jump)
}

/** [rememberFastScroll] for a lazy list. */
@Composable
internal fun rememberFastScroll(
    identity: Any?,
    list: LazyListState,
    cursor: LibraryPageCursor,
    rowCount: Int,
    leading: Int,
    request: (Int) -> Unit,
): FastScrollBinding = rememberFastScroll(identity, cursor, rowCount, leading,
    firstVisibleItem = { list.firstVisibleItemIndex }, scrollTo = { list.scrollToItem(it) }, request = request)

/** How many items a windowed list shows before its first row: progress and an error above it. */
internal fun LibraryPageCursor.leadingItems(heading: Boolean): Int =
    (if (heading && windowStart == 0) 1 else 0) + (if (isLoadingPrevious) 1 else 0) +
        (if (showsPreviousError) 1 else 0)

/**
 * The absolute offset of the first row on screen, given the lazy index of the first visible item
 * and how many items ([leading]) come before the window's rows.
 */
internal fun firstVisibleOffset(firstVisibleItem: Int, leading: Int, windowStart: Int, rowCount: Int): Int =
    windowStart + (firstVisibleItem - leading).coerceIn(0, (rowCount - 1).coerceAtLeast(0))

private data class PendingJump(val offset: Int, val seenLoading: Boolean = false)
