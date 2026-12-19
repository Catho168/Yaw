package com.mengark.yaw.ui

import android.content.Context
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private object AppIcons {
    private val cache = LruCache<String, ImageBitmap>(96)
    private val missing = java.util.Collections.synchronizedSet(HashSet<String>())

    fun get(pkg: String): ImageBitmap? = cache.get(pkg)

    fun knownMissing(pkg: String): Boolean = pkg in missing

    suspend fun load(context: Context, pkg: String): ImageBitmap? = withContext(Dispatchers.IO) {
        if (cache.get(pkg) != null) return@withContext cache.get(pkg)
        runCatching {
            context.packageManager.getApplicationIcon(pkg)
                .toBitmap(ICON_PX, ICON_PX)
                .asImageBitmap()
        }.getOrNull().also { icon ->
            if (icon != null) cache.put(pkg, icon) else missing += pkg
        }
    }

    private const val ICON_PX = 96
}

/** 按包名取应用图标；卸载的应用与解析失败返回 null，由调用方画字母兜底。 */
@Composable
fun rememberAppIcon(pkg: String): ImageBitmap? {
    val context = LocalContext.current
    var icon by remember(pkg) { mutableStateOf(AppIcons.get(pkg)) }
    LaunchedEffect(pkg) {
        if (icon == null && !AppIcons.knownMissing(pkg)) {
            icon = AppIcons.load(context.applicationContext, pkg)
        }
    }
    return icon
}
