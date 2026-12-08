package com.pengnini.app.ui.common

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.res.stringResource
import com.pengnini.app.R
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pengnini.app.ui.theme.Radius
import com.pengnini.app.ui.theme.Space
import com.pengnini.app.ui.theme.TextSize
import com.pengnini.app.ui.theme.Tone

/** 화면 폭 구분. 태블릿(600dp 이상)이면 여백·열 수·2단 배치를 넓게 쓴다. */
@Composable
fun isWide(): Boolean = LocalConfiguration.current.screenWidthDp >= 600

/** 가로 태블릿인지. 카드·패널을 크게 쓰는 기준(메뉴 위치는 [usesSideNav]). */
@Composable
fun usesRail(): Boolean = LocalConfiguration.current.let {
    it.screenWidthDp >= 840 && it.screenWidthDp > it.screenHeightDp && it.screenHeightDp >= 520
}

/**
 * 메뉴를 왼쪽 사이드바로 둘지. 가로 화면이면 휴대폰도 사이드바 — 하단바(78dp)가 낮은 가로 화면 높이의
 * 5분의 1을 잡아먹지 않게.
 */
@Composable
fun usesSideNav(): Boolean = LocalConfiguration.current.let {
    it.screenWidthDp > it.screenHeightDp && it.screenWidthDp >= 600
}

@Composable
fun pagePadding(): Dp = if (isWide()) 34.dp else Space.lg

/** 쫀득하게 눌렸다 돌아오는 움직임에 쓰는 스프링. */
val BounceSpring = spring<Float>(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)

/** 누르는 동안 살짝 줄어든다. */
fun Modifier.pressScale(source: InteractionSource, to: Float = 0.955f): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        if (pressed) to else 1f,
        if (pressed) spring(stiffness = Spring.StiffnessHigh) else BounceSpring,
        label = "press",
    )
    graphicsLayer { scaleX = s; scaleY = s }
}

/** 누르기 + 눌림 움직임. 물결 대신 크기로 반응한다. */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bounceClick(
    enabled: Boolean = true,
    scale: Float = 0.955f,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    pressScale(source, scale).combinedClickable(
        interactionSource = source,
        indication = null,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
    )
}

/** 한 바퀴 이어지는 가는 테두리. 위가 조금 밝고 아래로 옅어져 유리 모서리처럼 보인다. */
fun Modifier.glassEdge(shape: Shape): Modifier = border(
    1.dp,
    Brush.verticalGradient(
        0f to Tone.edge.copy(alpha = 0.34f),
        0.45f to Tone.edge.copy(alpha = 0.11f),
        1f to Tone.edge.copy(alpha = 0.07f),
    ),
    shape,
)

/** 설정·폴더의 묶음 판. */
@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(Radius.panel)).background(Tone.s1),
        content = content,
    )
}

/** 선택 칩. 고르면 흰색. */
@Composable
fun PillChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val bg by animateColorAsState(if (selected) Tone.text else Tone.s1, label = "chipBg")
    val fg by animateColorAsState(if (selected) Tone.ink else Tone.text.copy(alpha = 0.82f), label = "chipFg")
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .bounceClick(scale = 0.92f, onLongClick = onLongClick, onClick = onClick)
            .clip(RoundedCornerShape(Radius.control))
            .background(bg)
            .height(36.dp)
            .padding(horizontal = 15.dp),
    ) {
        if (icon != null) Icon(icon, null, tint = fg, modifier = Modifier.size(15.dp))
        Text(text, fontSize = TextSize.body, fontWeight = FontWeight.Medium, color = fg, maxLines = 1)
    }
}

/** 네모 아이콘 버튼(검색 옆 정렬 등). */
@Composable
fun SquareButton(
    icon: ImageVector,
    label: String?,
    onClick: () -> Unit,
    tint: Color = Tone.text,
    enabled: Boolean = true,
    size: Dp = 44.dp,
) {
    Box(
        Modifier
            .bounceClick(enabled = enabled, scale = 0.88f, onClick = onClick)
            .size(size)
            .clip(RoundedCornerShape(13.dp))
            .background(Tone.s1),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (enabled) tint else Tone.text2, modifier = Modifier.size(21.dp))
    }
}

/** 화면의 주 동작. 흰 버튼 하나만 둔다. */
@Composable
fun PrimaryButton(text: String, onClick: () -> Unit, icon: ImageVector = Icons.Outlined.PlayArrow, enabled: Boolean = true) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .bounceClick(enabled = enabled, scale = 0.95f, onClick = onClick)
            .clip(shape)
            .background(Brush.verticalGradient(listOf(Color.White, Color(0xFFE6E1F2))))
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .height(46.dp)
            .padding(start = 18.dp, end = 22.dp),
    ) {
        Icon(icon, null, tint = Tone.ink, modifier = Modifier.size(20.dp))
        Text(text, color = Tone.ink, fontWeight = FontWeight.Bold, fontSize = TextSize.body)
    }
}

/** 미끄러지는 선택 막대. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val pos by animateFloatAsState(selected.toFloat(), spring(0.72f, Spring.StiffnessMediumLow), label = "seg")
    BoxWithConstraints(
        modifier.height(44.dp).clip(RoundedCornerShape(13.dp)).background(Tone.s1).padding(4.dp),
    ) {
        val w = maxWidth / options.size
        val shape = RoundedCornerShape(10.dp)
        Box(Modifier.offset(x = w * pos).width(w).fillMaxHeight().background(Tone.s3, shape).glassEdge(shape))
        Row(Modifier.fillMaxWidth().fillMaxHeight()) {
            options.forEachIndexed { i, t ->
                Box(
                    Modifier.width(w).fillMaxHeight().bounceClick(scale = 0.95f) { onSelect(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        t,
                        fontSize = TextSize.body,
                        fontWeight = FontWeight.SemiBold,
                        color = if (i == selected) Tone.text else Tone.text2,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** 검색이 없는 화면(폴더·설정·하위 화면)의 머리말. */
@Composable
fun PageHeader(title: String, onBack: (() -> Unit)? = null, actions: @Composable () -> Unit = {}) {
    val wide = isWide()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = pagePadding())
            .padding(top = if (wide) 22.dp else 10.dp, bottom = 10.dp)
            .heightIn(min = 44.dp),
    ) {
        if (onBack != null) {
            SquareButton(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(R.string.action_back), onClick = onBack)
        }
        Text(
            title,
            fontSize = if (wide && onBack == null) TextSize.pageTitle else TextSize.screenTitle,
            fontWeight = FontWeight.Bold,
            color = Tone.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        actions()
    }
}

/** 2단 화면 왼쪽 목록의 한 줄. */
@Composable
fun Modifier.listRow(selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier {
    val shape = RoundedCornerShape(14.dp)
    return this
        .fillMaxWidth()
        .bounceClick(scale = 0.975f, onLongClick = onLongClick, onClick = onClick)
        .then(if (selected) Modifier.background(MaterialTheme.colorScheme.surfaceVariant, shape).glassEdge(shape) else Modifier)
}
