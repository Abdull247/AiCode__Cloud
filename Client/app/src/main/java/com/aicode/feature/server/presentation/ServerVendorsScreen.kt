package com.aicode.feature.server.presentation

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.navigationBarsPadding
import com.aicode.core.theme.Radius
import com.aicode.core.theme.Spacing
import com.aicode.core.ui.FloatingTabBar
import com.aicode.core.ui.FloatingTabItem
import com.aicode.feature.server.data.ServerModel
import com.aicode.feature.server.data.ServerVendor
import com.aicode.feature.settings.presentation.component.ModelLogoIcon
import com.aicode.feature.settings.presentation.component.brandLogoRes
import com.aicode.feature.settings.presentation.component.modelBrandKey
import compose.icons.FeatherIcons
import compose.icons.feathericons.AlertCircle
import compose.icons.feathericons.ArrowLeft
import compose.icons.feathericons.Check
import compose.icons.feathericons.ChevronRight
import compose.icons.feathericons.Cpu
import compose.icons.feathericons.Lock
import compose.icons.feathericons.RefreshCw
import compose.icons.feathericons.Search
import compose.icons.feathericons.Sliders

/**
 * Vendor pages for the Ai vendors setting: the list on one page, and one full
 * vendor page that slides in over it. The vendor page has a floating bottom bar
 * with two tabs (Config and Models), like the app did before the cloud split.
 */
@Composable
fun ServerVendorPages(
    listState: VendorListUiState,
    detailState: VendorDetailUiState,
    selectedVendorId: String?,
    onReload: () -> Unit,
    onOpenVendor: (String) -> Unit,
    onCloseVendor: () -> Unit,
    onReloadDetail: () -> Unit,
    onReloadModels: () -> Unit,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedContent(
        targetState = selectedVendorId,
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            val opening = targetState != null
            val enter = if (opening) {
                slideInHorizontally(tween(280)) { it } + fadeIn(tween(220))
            } else {
                slideInHorizontally(tween(280)) { -it / 3 } + fadeIn(tween(220))
            }
            val exit = if (opening) {
                slideOutHorizontally(tween(280)) { -it / 3 } + fadeOut(tween(180))
            } else {
                slideOutHorizontally(tween(280)) { it } + fadeOut(tween(180))
            }
            enter togetherWith exit
        },
        label = "vendor-page"
    ) { vendorId ->
        if (vendorId == null) {
            VendorListPage(state = listState, onReload = onReload, onOpenVendor = onOpenVendor)
        } else {
            ServerVendorDetailSection(
                state = detailState,
                onBack = onCloseVendor,
                onReload = onReloadDetail,
                onReloadModels = onReloadModels,
                onQueryChange = onQueryChange
            )
        }
    }
}

/** The vendor list: brand logo, name, type and model count, enabled state. */
@Composable
fun VendorListPage(
    state: VendorListUiState,
    onReload: () -> Unit,
    onOpenVendor: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.lg, end = Spacing.sm, top = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (state.vendors.isEmpty()) "Ai vendors" else "${state.vendors.size} AI vendors",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = onReload, enabled = !state.refreshing) {
                if (state.refreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(FeatherIcons.RefreshCw, contentDescription = "Reload vendors")
                }
            }
        }
        if (state.fromCache) {
            InfoBanner(text = "Showing the saved list. Tap reload for fresh data.", error = false)
        }
        state.error?.let { message ->
            InfoBanner(text = message, error = true, onRetry = onReload)
        }
        when {
            state.loading -> CenterBox {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.height(Spacing.md))
                    Text(
                        "Loading AI vendors...",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            state.vendors.isEmpty() -> CenterBox {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "No vendors yet",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(Spacing.xs))
                    Text(
                        "The server has no vendor catalog. Check the server config.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(Spacing.md))
                    TextButton(onClick = onReload) { Text("Try again") }
                }
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Spacing.lg,
                    end = Spacing.lg,
                    top = Spacing.xs,
                    bottom = Spacing.xl
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(state.vendors, key = { it.id }) { vendor ->
                    VendorRow(vendor = vendor, onClick = { onOpenVendor(vendor.id) })
                }
            }
        }
    }
}

@Composable
private fun VendorRow(vendor: ServerVendor, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            VendorLogo(name = vendor.name, size = 38.dp)
            Spacer(Modifier.width(Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = vendor.name,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Pill(text = vendor.type.ifBlank { "vendor" })
                    Pill(text = "${vendor.modelCount} models")
                    if (!vendor.hasApiKey) {
                        Icon(
                            FeatherIcons.Lock,
                            contentDescription = "No API key on the server",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.width(Spacing.xs))
            Pill(
                text = if (vendor.enabled) "Enabled" else "Disabled",
                color = if (vendor.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Icon(
                FeatherIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

/**
 * One vendor as a full page: header, two pager pages (Config and Models) and a
 * floating bottom tab bar. The tab bar removes itself from the content height, so
 * the pages keep a bottom padding.
 */
@Composable
fun ServerVendorDetailSection(
    state: VendorDetailUiState,
    onBack: () -> Unit,
    onReload: () -> Unit,
    onReloadModels: () -> Unit,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val pagerState = rememberPagerState { 2 }
    val tabs = remember {
        listOf(
            FloatingTabItem(FeatherIcons.Sliders, "Config"),
            FloatingTabItem(FeatherIcons.Cpu, "Models")
        )
    }
    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(FeatherIcons.ArrowLeft, contentDescription = "Back to vendors")
                }
                VendorLogo(name = state.vendor?.name.orEmpty(), size = 30.dp)
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = state.vendor?.name ?: "Vendor",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                IconButton(onClick = onReload, enabled = !state.loading) {
                    if (state.loading) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(FeatherIcons.RefreshCw, contentDescription = "Reload vendor details")
                    }
                }
            }

            if (state.loading && state.vendor == null) {
                CenterBox {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 3.dp)
                }
                return@Column
            }

            if (state.error != null && state.vendor == null) {
                CenterBox {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            FeatherIcons.AlertCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error
                        )
                        Spacer(Modifier.height(Spacing.xs))
                        Text(
                            state.error,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(onClick = onReload) { Text("Try again") }
                    }
                }
                return@Column
            }

            val vendor = state.vendor ?: return@Column
            if (state.fromCache) {
                InfoBanner(text = "Showing saved details. The server is not reachable now.", error = false)
            }
            state.error?.let { message ->
                InfoBanner(text = message, error = true, onRetry = onReload)
            }

            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                pageSpacing = 0.dp
            ) { page ->
                if (page == 0) {
                    VendorDetails(vendor)
                } else {
                    VendorModels(
                        state = state,
                        onQueryChange = onQueryChange,
                        onReloadModels = onReloadModels
                    )
                }
            }
        }

        FloatingTabBar(
            pagerState = pagerState,
            items = tabs,
            maskColor = MaterialTheme.colorScheme.background,
            isScrolling = pagerState.isScrollInProgress,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        )
    }
}

@Composable
private fun VendorDetails(vendor: ServerVendor) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = Spacing.lg,
            end = Spacing.lg,
            top = Spacing.xs,
            bottom = 88.dp
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
        item {
            DetailCard {
                DetailRow("Status", if (vendor.enabled) "Enabled" else "Disabled")
                DetailRow("API key", if (vendor.hasApiKey) "Set on the server" else "Not set")
                DetailRow("Type", vendor.type.ifBlank { "-" })
                DetailRow("Default model", vendor.defaultModel.ifBlank { "-" })
                DetailRow("Base URL", vendor.baseUrl.ifBlank { "-" })
                vendor.apiPath.takeIf { it.isNotBlank() }?.let { DetailRow("API path", it) }
                vendor.apiKeyEnv.takeIf { it.isNotBlank() }?.let { DetailRow("Key variable", it) }
                vendor.websiteUrl?.takeIf { it.isNotBlank() }?.let { DetailRow("Website", it) }
            }
        }
        if (vendor.description.isNotBlank()) {
            item {
                DetailCard {
                    Text(
                        text = vendor.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        if (vendor.tags.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier.padding(top = Spacing.xs),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    vendor.tags.forEach { tag -> Pill(text = tag) }
                }
            }
        }
        item {
            Row(
                modifier = Modifier.padding(top = Spacing.md),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    FeatherIcons.Cpu,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = "${vendor.modelCount} models on this vendor",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun VendorModels(
    state: VendorDetailUiState,
    onQueryChange: (String) -> Unit,
    onReloadModels: () -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = state.query,
            onValueChange = onQueryChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg, vertical = Spacing.xs),
            singleLine = true,
            placeholder = { Text("Filter models") },
            leadingIcon = {
                Icon(
                    FeatherIcons.Search,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(Radius.md)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.lg),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (state.modelsLoading) "Loading models..." else "${state.models.size} models",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = onReloadModels, enabled = !state.modelsLoading) {
                Text("Reload")
            }
        }
        when {
            state.modelsLoading && state.models.isEmpty() -> CenterBox {
                CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 3.dp)
            }

            state.models.isEmpty() -> CenterBox {
                Text(
                    text = if (state.query.isBlank()) "No models for this vendor." else "No model matches the filter.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = Spacing.lg,
                    end = Spacing.lg,
                    top = Spacing.xs,
                    bottom = 96.dp
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(state.models, key = { it.id }) { model -> ModelRow(model) }
            }
        }
    }
}

@Composable
private fun ModelRow(model: ServerModel) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ModelLogoIcon(modelName = model.id, size = 22.dp)
            Spacer(Modifier.width(Spacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.label,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (model.id != model.label) {
                    Text(
                        text = model.id,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (model.contextLabel.isNotBlank()) {
                Spacer(Modifier.width(Spacing.sm))
                Pill(text = model.contextLabel)
            }
            if (!model.enabled) {
                Spacer(Modifier.width(Spacing.xs))
                Text(
                    text = "Off",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** Brand logo of a vendor, with the first letter as the fallback. */
@Composable
fun VendorLogo(name: String, size: Dp = 40.dp, modifier: Modifier = Modifier) {
    val res = if (name.isBlank()) null else brandLogoRes(modelBrandKey(name))
    Box(
        modifier = modifier
            .size(size)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(size / 4)),
        contentAlignment = Alignment.Center
    ) {
        if (res != null) {
            Image(
                painter = painterResource(res),
                contentDescription = null,
                modifier = Modifier.size(size * 0.6f)
            )
        } else {
            Text(
                text = name.take(1).uppercase().ifBlank { "?" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun DetailCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(104.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun Pill(text: String, color: androidx.compose.ui.graphics.Color? = null) {
    val tint = color ?: MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = tint.copy(alpha = 0.12f)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun InfoBanner(
    text: String,
    error: Boolean,
    onRetry: (() -> Unit)? = null
) {
    val color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = color.copy(alpha = 0.08f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = color,
                modifier = Modifier.weight(1f)
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) { Text("Retry") }
            }
        }
    }
}

@Composable
private fun CenterBox(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(Spacing.lg),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}
