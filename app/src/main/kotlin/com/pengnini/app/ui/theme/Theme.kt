package com.pengnini.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/*
 * 거의 무채색에 보랏빛을 아주 약하게 섞는다. 색은 작품 썸네일이 낸다.
 * - 흰색: 선택된 칩·주 버튼
 * - 연보라(accent): 스크립트·재생 중·켜짐 표시에만
 * 농도를 바꾸려면 이 파일만 고치면 된다.
 */
object Tone {
    val bg = Color(0xFF0D0B13)
    val bgTop = Color(0xFF15111F)
    val s1 = Color(0xFF181620)
    val s2 = Color(0xFF23202E)
    val s3 = Color(0xFF363145)
    val line = Color(0xFFD9CCFF).copy(alpha = 0.09f)
    val text = Color(0xFFF3F1F8)
    val text2 = Color(0xFF9894A6)
    val ink = Color(0xFF14111C)
    val accent = Color(0xFFB8A6FF)
    val track = Color(0xFF8A7CB8)
    val selected = Color(0xFFC4B2FF).copy(alpha = 0.12f)
    val edge = Color(0xFFE6DCFF)
    val heart = Color(0xFFE58AA0)
}

private val Scheme = darkColorScheme(
    primary = Tone.accent,
    onPrimary = Tone.ink,
    primaryContainer = Tone.text,
    onPrimaryContainer = Tone.ink,
    secondary = Tone.accent,
    onSecondary = Tone.ink,
    secondaryContainer = Tone.text,
    onSecondaryContainer = Tone.ink,
    tertiary = Tone.accent,
    background = Tone.bg,
    onBackground = Tone.text,
    surface = Tone.bg,
    onSurface = Tone.text,
    surfaceVariant = Tone.s2,
    onSurfaceVariant = Tone.text2,
    surfaceTint = Color.Transparent,
    surfaceBright = Tone.s3,
    surfaceDim = Tone.bg,
    surfaceContainerLowest = Tone.bg,
    surfaceContainerLow = Tone.s1,
    surfaceContainer = Tone.s1,
    surfaceContainerHigh = Tone.s1,
    surfaceContainerHighest = Tone.s2,
    error = Tone.heart,
    outline = Color(0xFF3A3647),
    outlineVariant = Color(0xFF221E2C),
)

/** 다크 고정(테마 선택 없음). */
@Composable
fun PengniniTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
