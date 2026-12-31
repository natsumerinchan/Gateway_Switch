package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.BuildConfig
import com.example.R
import com.example.ui.components.NativeScrollContainer
import com.example.ui.components.SmallTagPill
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.MonoValueStyle
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val REPO_URL = "https://github.com/natsumerinchan/Gateway_Switch"
private const val DEVELOPER_LOGIN = "natsumerinchan"
private const val DEVELOPER_URL = "https://github.com/natsumerinchan"
private const val CONTRIBUTORS_URL = "https://github.com/natsumerinchan/Gateway_Switch/graphs/contributors"
private const val AVATAR_CACHE_MAX_AGE_MS = 7L * 24L * 60L * 60L * 1000L

private val avatarMemoryCache = ConcurrentHashMap<String, ImageBitmap>()

private val MIT_LICENSE_TEXT = """
MIT License

Copyright (c) 2026 natsumerinchan

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
""".trimIndent()

private data class BuildContributor(
    val name: String,
    val commits: Int,
    val githubLogin: String? = null,
)

private fun parseBuildContributors(raw: String): List<BuildContributor> =
    raw.lineSequence()
        .mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size < 2) return@mapNotNull null
            val name = parts[0].trim()
            val commits = parts[1].trim().toIntOrNull() ?: return@mapNotNull null
            val login = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
            if (name.isEmpty() || commits <= 0) null else BuildContributor(name, commits, login)
        }
        .toList()

private fun openExternalUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        Toast.makeText(
            context,
            context.getString(R.string.about_open_browser_failed),
            Toast.LENGTH_SHORT,
        ).show()
    }
}

private suspend fun loadGithubAvatar(context: Context, login: String): ImageBitmap? =
    withContext(Dispatchers.IO) {
        val safeLogin = login.trim().filter { it.isLetterOrDigit() || it == '-' }
        if (safeLogin.isEmpty()) return@withContext null

        avatarMemoryCache[safeLogin]?.let { return@withContext it }

        val cacheDir = File(context.cacheDir, "avatars")
        val cacheFile = File(cacheDir, "$safeLogin.png")
        if (cacheFile.exists() && cacheFile.length() > 0L) {
            val cached = runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath)?.asImageBitmap() }.getOrNull()
            if (cached != null) {
                avatarMemoryCache[safeLogin] = cached
                val ageMs = System.currentTimeMillis() - cacheFile.lastModified()
                if (ageMs < AVATAR_CACHE_MAX_AGE_MS) {
                    return@withContext cached
                }
            }
        }

        val bytes = fetchAvatarBytes("https://github.com/$safeLogin.png?size=160")
            ?: return@withContext avatarMemoryCache[safeLogin]
        val bitmap = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull()
            ?: return@withContext avatarMemoryCache[safeLogin]

        avatarMemoryCache[safeLogin] = bitmap
        runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            cacheFile.writeBytes(bytes)
        }
        bitmap
    }

private fun fetchAvatarBytes(initialUrl: String): ByteArray? = runCatching {
    var currentUrl = initialUrl
    repeat(4) {
        val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 5_000
            readTimeout = 5_000
            instanceFollowRedirects = true
        }
        try {
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: return@runCatching null
                currentUrl = loc
            } else if (code == HttpURLConnection.HTTP_OK) {
                return@runCatching conn.inputStream.use { it.readBytes() }.takeIf { it.isNotEmpty() }
            } else {
                return@runCatching null
            }
        } finally {
            conn.disconnect()
        }
    }
    null
}.getOrNull()

@Composable
private fun GithubAvatar(
    displayName: String,
    githubLogin: String?,
    size: Dp,
    fallbackContainerColor: Color,
    fallbackContentColor: Color,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var avatarBitmap by remember(githubLogin) {
        mutableStateOf(githubLogin?.let { avatarMemoryCache[it] })
    }

    LaunchedEffect(githubLogin) {
        if (!githubLogin.isNullOrBlank()) {
            loadGithubAvatar(context, githubLogin)?.let { loaded ->
                avatarBitmap = loaded
            }
        }
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(fallbackContainerColor),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = avatarBitmap
        if (bitmap != null) {
            Image(
                bitmap = bitmap,
                contentDescription = stringResource(R.string.about_avatar_desc, displayName),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = displayName.firstOrNull()?.uppercase() ?: "?",
                style = MaterialTheme.typography.labelLarge,
                color = fallbackContentColor,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AboutScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val versionLabel = if (BuildConfig.VERSION_NAME.startsWith("v", ignoreCase = true)) {
        BuildConfig.VERSION_NAME
    } else {
        "v${BuildConfig.VERSION_NAME}"
    }
    val contributors = remember { parseBuildContributors(BuildConfig.BUILD_CONTRIBUTORS) }
    val mainCommitCount = BuildConfig.MAIN_BRANCH_COMMIT_COUNT
    var licenseExpanded by rememberSaveable { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        // Subpage header with back navigation back to Settings
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("about_back_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.action_back),
                    tint = MaterialTheme.colorScheme.onBackground,
                )
            }
            Text(
                text = stringResource(R.string.about_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
            )
        }

        NativeScrollContainer(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Hero app identity card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                        MaterialTheme.colorScheme.surface,
                                    ),
                                ),
                            )
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                            modifier = Modifier.size(68.dp),
                        ) {
                            Image(
                                painter = painterResource(R.drawable.gateway_icon_v3_1797790031488),
                                contentDescription = stringResource(R.string.app_name),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.app_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SmallTagPill(
                                text = versionLabel,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            SmallTagPill(
                                text = "Build ${BuildConfig.VERSION_CODE}",
                                color = MaterialTheme.colorScheme.secondary,
                            )
                            SmallTagPill(
                                text = stringResource(R.string.about_license_badge),
                                color = MaterialTheme.colorScheme.tertiary,
                            )
                        }
                    }
                }

                // Developer card (no commit count, no visible URL, direct tap to browser)
                AboutSectionCard(
                    icon = Icons.Filled.Person,
                    title = stringResource(R.string.about_developer_title),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
                        onClick = { openExternalUrl(context, DEVELOPER_URL) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("about_developer_row"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            GithubAvatar(
                                displayName = DEVELOPER_LOGIN,
                                githubLogin = DEVELOPER_LOGIN,
                                size = 44.dp,
                                fallbackContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                fallbackContentColor = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = DEVELOPER_LOGIN,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = stringResource(R.string.about_open_profile_desc, DEVELOPER_LOGIN),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // Contributors card (compile-time snapshot + main branch commit count, no visible URL)
                AboutSectionCard(
                    icon = Icons.Filled.Group,
                    title = stringResource(R.string.about_contributors_title),
                    trailing = {
                        SmallTagPill(
                            text = stringResource(R.string.about_contributors_commits_badge, mainCommitCount),
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    },
                ) {
                    if (contributors.isNotEmpty()) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            contributors.forEach { contributor ->
                                val contributorId = contributor.githubLogin ?: contributor.name
                                val profileUrl = contributor.githubLogin?.let { "https://github.com/$it" }
                                val rowModifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.65f))
                                    .then(
                                        if (profileUrl != null) {
                                            Modifier.clickable { openExternalUrl(context, profileUrl) }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(horizontal = 12.dp, vertical = 10.dp)

                                Row(
                                    modifier = rowModifier,
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    GithubAvatar(
                                        displayName = contributorId,
                                        githubLogin = contributor.githubLogin,
                                        size = 32.dp,
                                        fallbackContainerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.16f),
                                        fallbackContentColor = MaterialTheme.colorScheme.tertiary,
                                    )
                                    Text(
                                        text = contributorId,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(R.string.about_contributor_commits, contributor.commits),
                                        style = MonoValueStyle.copy(fontSize = 11.sp),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    FilledTonalButton(
                        onClick = { openExternalUrl(context, CONTRIBUTORS_URL) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("about_open_contributors_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.about_open_contributors),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // App introduction & capabilities card
                AboutSectionCard(
                    icon = Icons.Filled.Info,
                    title = stringResource(R.string.about_intro_title),
                ) {
                    Text(
                        text = stringResource(R.string.about_intro_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    FeatureHighlightRow(
                        icon = Icons.AutoMirrored.Filled.AltRoute,
                        title = stringResource(R.string.about_feature_switch_title),
                        desc = stringResource(R.string.about_feature_switch_desc),
                    )
                    FeatureHighlightRow(
                        icon = Icons.Filled.VpnKey,
                        title = stringResource(R.string.about_feature_vpn_title),
                        desc = stringResource(R.string.about_feature_vpn_desc),
                    )
                    FeatureHighlightRow(
                        icon = Icons.Filled.NetworkCheck,
                        title = stringResource(R.string.about_feature_inspect_title),
                        desc = stringResource(R.string.about_feature_inspect_desc),
                    )
                    FeatureHighlightRow(
                        icon = Icons.Filled.RestartAlt,
                        title = stringResource(R.string.about_feature_boot_title),
                        desc = stringResource(R.string.about_feature_boot_desc),
                    )
                    FeatureHighlightRow(
                        icon = Icons.Filled.Palette,
                        title = stringResource(R.string.about_feature_appearance_title),
                        desc = stringResource(R.string.about_feature_appearance_desc),
                    )
                    FeatureHighlightRow(
                        icon = Icons.Filled.History,
                        title = stringResource(R.string.about_feature_logs_title),
                        desc = stringResource(R.string.about_feature_logs_desc),
                    )
                }

                // Repository link card (no visible URL, no copy button, direct jump to browser)
                AboutSectionCard(
                    icon = Icons.Filled.Code,
                    title = stringResource(R.string.about_repo_title),
                ) {
                    Text(
                        text = stringResource(R.string.about_repo_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FilledTonalButton(
                        onClick = { openExternalUrl(context, REPO_URL) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("about_open_github_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.about_open_github),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Collapsible MIT License card
                AboutSectionCard(
                    icon = Icons.Filled.Gavel,
                    title = stringResource(R.string.about_license_title),
                ) {
                    Text(
                        text = stringResource(R.string.about_license_summary),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(
                        onClick = { licenseExpanded = !licenseExpanded },
                        modifier = Modifier.testTag("about_mit_license_toggle"),
                    ) {
                        Icon(
                            imageVector = if (licenseExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = stringResource(
                                if (licenseExpanded) R.string.action_collapse
                                else R.string.action_expand,
                            ),
                        )
                    }
                    AnimatedVisibility(
                        visible = licenseExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        SelectionContainer {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.background.copy(alpha = 0.7f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("about_mit_license_text"),
                            ) {
                                Text(
                                    text = MIT_LICENSE_TEXT,
                                    style = MonoCodeStyle.copy(fontSize = 11.sp, lineHeight = 16.sp),
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                )
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.about_tech_footer),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun AboutSectionCard(
    icon: ImageVector,
    title: String,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun FeatureHighlightRow(
    icon: ImageVector,
    title: String,
    desc: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            modifier = Modifier
                .padding(top = 2.dp)
                .size(28.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
