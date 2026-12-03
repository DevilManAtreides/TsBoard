// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import helium314.keyboard.latin.R
import helium314.keyboard.latin.utils.JniUtils
import helium314.keyboard.latin.utils.Theme
import helium314.keyboard.latin.utils.UncachedInputMethodManagerUtils
import helium314.keyboard.latin.utils.previewDark
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

private val bgTop = Color(0xFF0B1250)
private val bgBottom = Color(0xFF04061A)
private val keyBase = Color(0xFF121B58)
private val accentA = Color(0xFF7C5CFF)
private val accentB = Color(0xFF22D3EE)

@Composable
fun WelcomeWizard(
    close: () -> Unit,
    finish: () -> Unit
) {
    val ctx = LocalContext.current
    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    fun determineStep(): Int = when {
        !UncachedInputMethodManagerUtils.isThisImeEnabled(ctx, imm) -> 0
        !UncachedInputMethodManagerUtils.isThisImeCurrent(ctx, imm) -> 2
        else -> 3
    }
    var step by rememberSaveable { mutableIntStateOf(determineStep()) }
    val scope = rememberCoroutineScope { Dispatchers.IO }
    LaunchedEffect(step) {
        if (step == 2)
            scope.launch {
                while (step == 2 && !UncachedInputMethodManagerUtils.isThisImeCurrent(ctx, imm)) {
                    delay(50)
                }
                step = 3
            }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        step = determineStep()
    }
    val appName = stringResource(ctx.applicationInfo.labelRes)

    // animation clock in seconds, only read while drawing
    val time = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val start = withFrameNanosCompat()
        while (true) time.floatValue = (withFrameNanosCompat() - start) / 1_000_000_000f
    }
    val logoFrac by animateFloatAsState(
        if (step == 0) 0.36f else 0.17f,
        tween(900, easing = FastOutSlowInEasing), label = "logoFrac"
    )
    val logoSize by animateDpAsState(
        if (step == 0) 190.dp else 112.dp,
        tween(900, easing = FastOutSlowInEasing), label = "logoSize"
    )
    // logo pop-in
    val pop = remember { Animatable(0f) }
    val spin = remember { Animatable(-35f) }
    LaunchedEffect(Unit) {
        delay(350)
        launch { spin.animateTo(0f, spring(0.5f, Spring.StiffnessLow)) }
        pop.animateTo(1f, spring(0.42f, Spring.StiffnessLow))
    }
    val bob by rememberInfiniteTransition(label = "bob").animateFloat(
        -5f, 5f, infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "bob"
    )

    BoxWithConstraints(Modifier.fillMaxSize().background(bgBottom)) {
        KeyWave(time, logoFrac)
        val logoTop = maxHeight * logoFrac - logoSize / 2
        Image(
            painterResource(R.drawable.tsb_logo), null,
            Modifier
                .align(Alignment.TopCenter)
                .offset(y = logoTop)
                .size(logoSize)
                .graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                    rotationZ = spin.value
                    translationY = bob * density
                }
        )
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxSize()
                .padding(top = logoTop + logoSize + 24.dp)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .widthIn(max = 480.dp)
                .padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AnimatedContent(
                targetState = step == 0,
                transitionSpec = {
                    (fadeIn(tween(500, 250)) + slideInVertically(tween(500, 250)) { it / 6 }) togetherWith fadeOut(tween(200))
                },
                label = "stage"
            ) { splash ->
                if (splash) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Reveal(900) {
                            Text(
                                stringResource(R.string.setup_welcome_title, appName),
                                style = MaterialTheme.typography.displaySmall,
                                fontWeight = FontWeight.Bold,
                                textAlign = TextAlign.Center,
                                color = Color.White,
                            )
                        }
                        if (JniUtils.sHaveGestureLib)
                            Reveal(1200) {
                                Text(
                                    stringResource(R.string.setup_welcome_additional_description),
                                    style = MaterialTheme.typography.titleMedium,
                                    textAlign = TextAlign.Center,
                                    color = Color.White.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        Spacer(Modifier.height(36.dp))
                        Reveal(1500) {
                            StartButton(stringResource(R.string.setup_start_action)) {
                                if (determineStep() == 0)
                                    launcher.launch(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS).addCategory(Intent.CATEGORY_DEFAULT))
                                else step = determineStep()
                            }
                        }
                    }
                } else {
                    val done = step == 3
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            stringResource(if (done) R.string.setup_step3_title else R.string.setup_step2_title, appName),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            color = Color.White,
                        )
                        Text(
                            stringResource(if (done) R.string.setup_step3_instruction else R.string.setup_step2_instruction, appName),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = TextAlign.Center,
                            color = Color.White.copy(alpha = 0.7f),
                            modifier = Modifier.padding(top = 8.dp, bottom = 24.dp)
                        )
                        Reveal(300) {
                            OptionCard(
                                painterResource(if (done) R.drawable.ic_setup_check else R.drawable.ic_setup_select),
                                stringResource(R.string.setup_step2_action),
                                highlighted = !done,
                                imm::showInputMethodPicker
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Reveal(450) {
                            OptionCard(
                                painterResource(R.drawable.sym_keyboard_language_switch),
                                stringResource(R.string.setup_step3_action),
                                highlighted = done,
                                close
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                        Reveal(600) {
                            OptionCard(
                                painterResource(R.drawable.ic_setup_key),
                                stringResource(R.string.setup_skip_action),
                                highlighted = false,
                                finish
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun withFrameNanosCompat(): Long = withFrameNanos { it }

@Composable
private fun Reveal(delayMs: Int, content: @Composable () -> Unit) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(delayMs.toLong())
        shown = true
    }
    AnimatedVisibility(
        shown,
        enter = fadeIn(tween(450)) + slideInVertically(tween(450, easing = FastOutSlowInEasing)) { it / 2 }
    ) { content() }
}

@Composable
private fun StartButton(text: String, onClick: () -> Unit) {
    val pulse by rememberInfiniteTransition(label = "pulse").animateFloat(
        1f, 1.04f, infiniteRepeatable(tween(1100, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse"
    )
    Box(
        Modifier
            .graphicsLayer { scaleX = pulse; scaleY = pulse }
            .fillMaxWidth(0.85f)
            .height(56.dp)
            .clip(CircleShape)
            .background(Brush.horizontalGradient(listOf(accentA, accentB)))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = Color.White)
    }
}

@Composable
private fun OptionCard(icon: Painter, text: String, highlighted: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (highlighted) Color(0x553B3FD0) else Color(0x331B2A7A))
            .border(1.dp, if (highlighted) accentB.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.12f), shape)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center
        ) { Icon(icon, null, Modifier.size(26.dp), tint = if (highlighted) accentB else Color.White) }
        Text(
            text,
            Modifier.padding(start = 16.dp),
            style = MaterialTheme.typography.titleMedium,
            color = Color.White
        )
    }
}

/** Full-screen keycap grid. The logo emits a ripple of rgb glow that spreads to the screen edges. */
@Composable
private fun KeyWave(time: State<Float>, logoFrac: Float) {
    Canvas(Modifier.fillMaxSize()) {
        val t = time.value
        val w = size.width
        val h = size.height
        val pitch = w / 6.5f
        val ox = w / 2f
        val oy = h * logoFrac
        drawRect(Brush.verticalGradient(listOf(bgTop, bgBottom)))
        val nx = (w / pitch / 2f).toInt() + 2
        val ny = (h / pitch / 2f).toInt() + 2
        val keySize = pitch * 0.84f
        for (iy in -ny..ny) for (ix in -nx..nx) {
            val cx = w / 2f + ix * pitch
            val cy = h / 2f + iy * pitch
            if (cx < -pitch || cx > w + pitch || cy < -pitch || cy > h + pitch) continue
            val d = hypot(cx - ox, cy - oy) / pitch
            var g = pulseGlow(t - 0.55f, d, 1f)
            if (t >= 5f) {
                val n = ((t - 5f) / 4.5f).toInt()
                for (k in maxOf(0, n - 1)..n) g += pulseGlow(t - (5f + k * 4.5f), d, 0.55f)
            }
            g = (g + 0.05f * (1f + sin(t * 1.3f - d * 0.7f))).coerceIn(0f, 1f)
            val hue = (d * 26f + t * 60f) % 360f
            val glow = Color.hsv(hue, 0.75f, 1f)
            val s = 1f + 0.08f * g
            val ks = keySize * s
            if (g > 0.15f) {
                val gs = ks + pitch * 0.22f * g
                drawRoundRect(
                    glow.copy(alpha = 0.25f * g),
                    Offset(cx - gs / 2f, cy - gs / 2f), Size(gs, gs), CornerRadius(gs * 0.28f)
                )
            }
            drawRoundRect(
                lerp(keyBase, glow, g * 0.85f),
                Offset(cx - ks / 2f, cy - ks / 2f), Size(ks, ks), CornerRadius(ks * 0.22f)
            )
        }
        // keep the text readable
        drawRect(
            Brush.verticalGradient(
                listOf(Color.Transparent, bgBottom.copy(alpha = 0.88f)),
                startY = h * 0.42f, endY = h * 0.72f
            )
        )
    }
}

/** A glow ring travelling outwards from the origin, [d] is the distance in keys. */
private fun pulseGlow(age: Float, d: Float, strength: Float): Float {
    val life = 3.4f
    if (age < 0f || age > life) return 0f
    val x = (d - age * 9f) / 2.2f
    return strength * exp(-x * x) * (1f - age / life)
}

@Preview
@Composable
private fun Preview() {
    Theme(previewDark) {
        WelcomeWizard({}) { }
    }
}
