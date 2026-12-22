package dev.spookcue.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.request.CachePolicy
import coil.request.ImageRequest
import dev.spookcue.R
import dev.spookcue.data.model.MovieCatalogItem
import dev.spookcue.ui.theme.CrimsonLight
import dev.spookcue.ui.theme.LunarWhite
import dev.spookcue.ui.theme.PureBlack

const val TMDB_POSTER_BASE_URL = "https://image.tmdb.org/t/p/w185"
const val TMDB_POSTER_WIDTH_PX = 185
const val TMDB_POSTER_HEIGHT_PX = 278

fun tmdbPosterUrl(posterPath: String?): String? =
    posterPath?.takeIf { it.isNotBlank() }?.let { "$TMDB_POSTER_BASE_URL$it" }

/**
 * Determines whether a movie qualifies for the "NEW" badge and carousel.
 * Guards against bogus future years (> currentYear + 1) from malformed source slugs.
 */
fun isRecentRelease(movie: MovieCatalogItem, currentYear: Int): Boolean {
    val yr = movie.releaseYear ?: 0
    return ("NEW" in movie.tags && (yr == 0 || yr <= currentYear + 1)) ||
        yr in (currentYear - 1)..(currentYear + 1)
}

/**
 * Shared Coil poster request sized to TMDB's w185 asset dimensions with RGB_565 decoding
 * to keep fast-scroll memory usage and GC pressure low across 1,200+ catalog rows.
 */
@Composable
fun rememberPosterImageRequest(
    posterUrl: String?,
    crossfadeMs: Int = 0
): ImageRequest {
    val context = LocalContext.current
    return remember(posterUrl, crossfadeMs) {
        ImageRequest.Builder(context)
            .data(posterUrl)
            .size(TMDB_POSTER_WIDTH_PX, TMDB_POSTER_HEIGHT_PX)
            .apply {
                if (crossfadeMs > 0) crossfade(crossfadeMs) else crossfade(false)
            }
            .allowRgb565(true)
            .memoryCachePolicy(CachePolicy.ENABLED)
            .diskCachePolicy(CachePolicy.ENABLED)
            .placeholder(R.drawable.ic_film_reel_spooky)
            .error(R.drawable.ic_film_reel_spooky)
            .build()
    }
}

/**
 * Shared GPU-accelerated color filter that subtly dims and desaturates movie posters
 * so bright cover art integrates comfortably with the pure-black OLED theater theme.
 */
val PosterDimColorFilter: ColorFilter = run {
    val sat = ColorMatrix().apply { setToSaturation(0.82f) }
    val scale = 0.80f
    val dim = ColorMatrix(
        floatArrayOf(
            scale, 0f, 0f, 0f, 0f,
            0f, scale, 0f, 0f, 0f,
            0f, 0f, scale, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )
    dim.timesAssign(sat)
    ColorFilter.colorMatrix(dim)
}

/**
 * Floating translucent dark pill badge for newly released movies.
 */
@Composable
fun NewBadge(
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    Surface(
        color = PureBlack.copy(alpha = 0.72f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, CrimsonLight.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 5.dp else 7.dp,
                vertical = if (compact) 2.dp else 2.5.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 3.5.dp else 4.dp)
                    .background(CrimsonLight, CircleShape)
            )
            Spacer(modifier = Modifier.width(if (compact) 3.dp else 4.dp))
            Text(
                text = "NEW",
                color = LunarWhite,
                fontSize = if (compact) 7.sp else 8.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = if (compact) 0.6.sp else 0.9.sp
            )
        }
    }
}
