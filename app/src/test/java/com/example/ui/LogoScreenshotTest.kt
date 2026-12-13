package com.example.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Visual verification for the brand logo surfaces after the XML/PNG split.
 *
 * Deliberately animation-free (no rememberInfiniteTransition anywhere in the
 * captured trees) so Robolectric can settle and capture deterministically.
 * The pulsing emblem itself only modulates alpha around this same vector.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// Plain Application: the real SurgeApplication boots WorkManager/cloud sync,
// which must not run inside screenshot tests.
@Config(sdk = [36], application = android.app.Application::class)
class LogoScreenshotTest {

    @Test
    fun vector_onDark() {
        captureRoboImage {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0A16))
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                // Single-tint approach used by SurgeLogo across the app (default MIDNIGHT accent).
                Image(
                    painter = painterResource(R.drawable.ic_notification),
                    contentDescription = null,
                    modifier = Modifier.size(240.dp),
                    contentScale = ContentScale.Fit,
                    colorFilter = ColorFilter.tint(Color(0xFF6C8CFF))
                )
            }
        }
    }

    @Test
    fun vector_onWhite() {
        captureRoboImage {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color.White)
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_notification),
                    contentDescription = null,
                    modifier = Modifier.size(240.dp),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }

    @Test
    fun lockupRow_dark() {
        captureRoboImage {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF0A0A16))
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xFF14142B))
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_notification),
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        contentScale = ContentScale.Fit,
                        colorFilter = ColorFilter.tint(Color(0xFF6C8CFF))
                    )
                    Text(
                        text = "Surge",
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Black,
                        fontSize = 32.sp,
                        color = Color.White
                    )
                    Text(
                        text = ".AI",
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 32.sp,
                        color = Color(0xFF4FD8E8)
                    )
                }
            }
        }
    }

    @Test
    fun notificationSilhouette() {
        captureRoboImage {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF222222))
                    .padding(32.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_notification),
                    contentDescription = null,
                    modifier = Modifier.size(96.dp),
                    contentScale = ContentScale.Fit
                )
            }
        }
    }
}
