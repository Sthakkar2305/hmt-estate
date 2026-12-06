package com.example.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.text.input.KeyboardType
import com.example.data.PaymentTransactionEntity
import com.example.data.PlatformConfigEntity
import com.example.data.PrismaCloudSyncState
import com.example.data.PropertyEntity
import com.example.data.PropertyUnlockEntity
import com.example.data.SiteVisitEntity
import com.example.data.UserAccountEntity
import com.example.data.UserRole
import com.example.security.AdminPinCheckResult
import com.example.security.AdminSecurityState
import kotlinx.coroutines.delay

@Composable
fun AdminPinLockScreen(
    securityState: AdminSecurityState,
    onUnlock: (String) -> AdminPinCheckResult,
    onRefreshState: () -> Unit,
    onBackToBuyer: () -> Unit
) {
    var pinInput by remember { mutableStateOf("") }
    var feedbackError by remember { mutableStateOf<String?>(null) }
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(securityState.banUntilEpochMs, securityState.isPermanentlyBanned) {
        if (!securityState.isPermanentlyBanned && securityState.banUntilEpochMs > System.currentTimeMillis()) {
            while (System.currentTimeMillis() < securityState.banUntilEpochMs) {
                nowMs = System.currentTimeMillis()
                delay(1000L)
            }
            nowMs = System.currentTimeMillis()
            onRefreshState()
        }
    }

    val isPermBanned = securityState.isPermanentlyBanned
    val isTempBanned = securityState.isTemporarilyBanned(nowMs)
    val remainingSec = securityState.remainingBanSeconds(nowMs)
    val isLockedOut = isPermBanned || isTempBanned

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag("admin_pin_lock_screen"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Card(
            shape = RoundedCornerShape(22.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = 4.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(
                    imageVector = Icons.Default.Lock,
                    contentDescription = "Locked",
                    tint = if (isPermBanned || isTempBanned) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(44.dp)
                )
                Text(
                    text = when {
                        isPermBanned -> "Device Permanently Banned"
                        isTempBanned -> "Device Banned (15 Min)"
                        else -> "Restricted Admin Access"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (isPermBanned) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )

                when {
                    isPermBanned -> {
                        Text(
                            text = "Too many failed attempts. This device is permanently blocked from Admin access.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    isTempBanned -> {
                        val mins = remainingSec / 60
                        val secs = remainingSec % 60
                        Text(
                            text = "3 wrong attempts detected. Try again in %02d:%02d.".format(mins, secs),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Text(
                            text = "Warning: Lockout ${securityState.lockoutStrikeCount} of 2. More than 2 lockouts causes a permanent ban.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> {
                        Text(
                            text = "Enter security code to continue. (${securityState.remainingTrials()} of 3 trials remaining)",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                if (!isLockedOut) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = {
                            pinInput = it
                            feedbackError = null
                        },
                        label = { Text("Security Code", maxLines = 1, softWrap = false) },
                        placeholder = { Text("Enter admin PIN", maxLines = 1) },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        isError = feedbackError != null,
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_pin_input")
                    )

                    feedbackError?.let { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Button(
                        onClick = {
                            val res = onUnlock(pinInput)
                            pinInput = ""
                            feedbackError = when (res) {
                                is AdminPinCheckResult.Success -> null
                                is AdminPinCheckResult.WrongPin ->
                                    "Incorrect code. ${res.remainingTrials} trial(s) left."
                                is AdminPinCheckResult.TempBanned15Min ->
                                    "3 wrong attempts. Device banned for 15 minutes."
                                is AdminPinCheckResult.PermanentlyBanned ->
                                    "Device permanently banned."
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("admin_pin_unlock_button")
                    ) {
                        Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Unlock", maxLines = 1, softWrap = false)
                    }
                }

                OutlinedButton(
                    onClick = onBackToBuyer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                ) {
                    Text("Back to Marketplace", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun AdminOverviewAndModerationScreen(
    users: List<UserAccountEntity>,
    properties: List<PropertyEntity>,
    visits: List<SiteVisitEntity>,
    payments: List<PaymentTransactionEntity>,
    unlocks: List<PropertyUnlockEntity>,
    cloudSyncState: PrismaCloudSyncState,
    onSyncNow: () -> Unit,
    onLockAdmin: () -> Unit,
    onApproveProperty: (PropertyEntity) -> Unit,
    onRejectProperty: (PropertyEntity, String) -> Unit,
    onToggleFeatured: (PropertyEntity) -> Unit,
    onRemoveProperty: (PropertyEntity) -> Unit
) {
    val activeListings = properties.count { it.moderationStatus == "ACTIVE" }
    val pendingListings = properties.count { it.moderationStatus == "PENDING_APPROVAL" }
    val capturedPayments = payments.filter { it.status == "CAPTURED" }
    val totalEarningsInr = capturedPayments.sumOf { it.totalAmountInr }
    val sellerEarningsInr = capturedPayments
        .filter { it.transactionCategory == "OWNER_REGISTRATION" }
        .sumOf { it.totalAmountInr }
    val buyerUnlockEarningsInr = capturedPayments
        .filter { it.transactionCategory == "BUYER_UNLOCK" }
        .sumOf { it.totalAmountInr }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_moderation_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.AdminPanelSettings,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "HMT Estate Admin",
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Badge(
                            containerColor = if (cloudSyncState.isConnectedToCloud) Color(0xFF1B5E20)
                            else MaterialTheme.colorScheme.secondary,
                            contentColor = Color.White
                        ) {
                            Text(
                                text = if (cloudSyncState.isConnectedToCloud) "PRISMA LIVE" else "LOCAL",
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onSyncNow,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Sync Data", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onLockAdmin,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_lock_button")
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Lock Panel", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        // Real-Time Earnings & Activity Grid
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Real-Time Dashboard", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AdminStatCard("Total Earnings", "₹%,d".format(totalEarningsInr), Modifier.weight(1f))
                    AdminStatCard("Seller Fees (₹1.5k)", "₹%,d".format(sellerEarningsInr), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AdminStatCard("Buyer Unlocks (₹89)", "₹%,d (${unlocks.size})".format(buyerUnlockEarningsInr), Modifier.weight(1f))
                    AdminStatCard("Inquiries / Visits", visits.size.toString(), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    AdminStatCard("Live / Pending", "$activeListings / $pendingListings", Modifier.weight(1f))
                    AdminStatCard("Registered Users", users.size.toString(), Modifier.weight(1f))
                }
            }
        }

        item {
            Text(
                text = "Seller Properties (${properties.size})",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1
            )
        }

        if (properties.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Live Properties Yet",
                    subtitle = "Seller properties submitted in Himmatnagar will appear here in real time."
                )
            }
        }

        items(properties, key = { "admin_prop_${it.id}" }) { property ->
            val photoCount = property.photoAnglesCsv.split(",").count { it.isNotBlank() }
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Badge(
                            containerColor = when (property.moderationStatus) {
                                "ACTIVE" -> Color(0xFF1B5E20)
                                "PENDING_APPROVAL" -> MaterialTheme.colorScheme.secondary
                                else -> MaterialTheme.colorScheme.error
                            },
                            contentColor = Color.White,
                            modifier = Modifier.weight(1f, fill = false)
                        ) {
                            Text(
                                text = property.moderationStatus,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = property.formattedPrice(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Text(
                        text = property.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${property.propertyType} • ${property.locality} • $photoCount Photos",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Seller: ${property.ownerName} • ${property.ownerPhone}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onApproveProperty(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("admin_approve_${property.id}")
                        ) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Approve", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                onRejectProperty(property, "Verification required")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Reject", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onToggleFeatured(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (property.isFeatured) "Unfeature" else "Feature",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { onRemoveProperty(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Remove", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminStatCard(label: String, value: String, modifier: Modifier = Modifier) {
    ElevatedCard(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun AdminUsersAndRevenueScreen(
    users: List<UserAccountEntity>,
    payments: List<PaymentTransactionEntity>,
    unlocks: List<PropertyUnlockEntity>,
    visits: List<SiteVisitEntity>,
    properties: List<PropertyEntity>,
    onToggleUserSuspend: (UserAccountEntity) -> Unit,
    onRefundPayment: (PaymentTransactionEntity) -> Unit,
    onExportReport: () -> Unit
) {
    var selectedSection by remember { mutableIntStateOf(0) }
    val sectionLabels = listOf(
        "All (${payments.size})",
        "Sellers",
        "Buyers (${unlocks.size})",
        "Inquiries (${visits.size})",
        "Users (${users.size})"
    )

    val sellerPayments = payments.filter { it.transactionCategory == "OWNER_REGISTRATION" }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_tracking_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Earnings & Tracking",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                OutlinedButton(onClick = onExportReport) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("CSV", maxLines = 1, softWrap = false)
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sectionLabels.forEachIndexed { idx, label ->
                    FilterChip(
                        selected = selectedSection == idx,
                        onClick = { selectedSection = idx },
                        label = { Text(label, maxLines = 1, softWrap = false) }
                    )
                }
            }
        }

        when (selectedSection) {
            0 -> {
                if (payments.isEmpty()) {
                    item {
                        EmptyMarketplaceState(
                            title = "No Live Payments Yet",
                            subtitle = "Seller registration and buyer unlock payments will show up here live."
                        )
                    }
                } else {
                    items(payments, key = { "admin_pay_${it.id}" }) { payment ->
                        AdminPaymentCard(payment = payment, onRefundPayment = onRefundPayment)
                    }
                }
            }

            1 -> {
                if (sellerPayments.isEmpty()) {
                    item {
                        Text(
                            text = "No seller registration fees recorded yet.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                } else {
                    items(sellerPayments, key = { "seller_pay_${it.id}" }) { payment ->
                        AdminPaymentCard(payment = payment, onRefundPayment = onRefundPayment)
                    }
                }
                items(properties, key = { "seller_prop_${it.id}" }) { prop ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(prop.title, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Seller: ${prop.ownerName} • ${prop.ownerPhone}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "${prop.propertyType} • ${prop.locality} • ${prop.moderationStatus}",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            2 -> {
                if (unlocks.isEmpty()) {
                    item {
                        Text(
                            text = "No ₹89 buyer address unlocks recorded yet.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                } else {
                    items(unlocks, key = { "buyer_unlock_${it.id}" }) { unlock ->
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = unlock.buyerName,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Badge(
                                        containerColor = Color(0xFF1B5E20),
                                        contentColor = Color.White
                                    ) {
                                        Text(
                                            text = "₹${unlock.amountPaidInr} • ${unlock.paymentMode}",
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = "Buyer Phone: ${unlock.buyerPhone} • ${unlock.buyerEmail}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "Property: ${unlock.propertyTitle} (${unlock.locality})",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "Unlocked Seller: ${unlock.ownerName} (${unlock.ownerPhone})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            3 -> {
                if (visits.isEmpty()) {
                    item {
                        Text(
                            text = "No buyer site visit inquiries yet.",
                            style = MaterialTheme.typography.bodyLarge
                        )
                    }
                } else {
                    items(visits, key = { "admin_visit_${it.id}" }) { visit ->
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = visit.visitorAlias,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = Color.White
                                    ) {
                                        Text(
                                            text = visit.status.uppercase(),
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = visit.propertyTitle,
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "${visit.visitDate} • ${visit.timeSlot} (${visit.visitMode})",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            else -> {
                items(users, key = { "admin_user_${it.id}" }) { user ->
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = user.fullName,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${user.role} • ${user.email}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (user.role != UserRole.ADMIN.name) {
                                Spacer(modifier = Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = { onToggleUserSuspend(user) },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Default.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (user.accountStatus == "ACTIVE") "Block" else "Allow",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminPaymentCard(
    payment: PaymentTransactionEntity,
    onRefundPayment: (PaymentTransactionEntity) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = payment.invoiceNumber,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = "₹%,d".format(payment.totalAmountInr),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1
                )
            }
            Text(
                text = payment.propertyTitle,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${payment.payerName} (${payment.payerPhone}) • ${payment.paymentMode}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Badge(
                    containerColor = if (payment.status == "CAPTURED") Color(0xFF1B5E20) else MaterialTheme.colorScheme.error,
                    contentColor = Color.White
                ) {
                    Text(
                        text = "${payment.transactionCategory} • ${payment.status}",
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                if (payment.status == "CAPTURED") {
                    OutlinedButton(onClick = { onRefundPayment(payment) }) {
                        Text("Refund", maxLines = 1, softWrap = false)
                    }
                }
            }
        }
    }
}

@Composable
fun AdminPlatformConfigScreen(
    config: PlatformConfigEntity,
    cloudSyncState: PrismaCloudSyncState,
    onSyncNow: () -> Unit,
    onSaveConfig: (ownerFee: Int, buyerUnlockFee: Int, validityDays: Int, testingBypassEnabled: Boolean, vercelUrl: String, razorpayKey: String) -> Unit,
    onUpdateAdminPin: (String) -> Unit,
    onLockAdmin: () -> Unit
) {
    var ownerRegistrationFee by remember(config) { mutableStateOf(config.standardListingFeeInr.toString()) }
    var buyerUnlockFee by remember(config) { mutableStateOf(config.buyerUnlockFeeInr.toString()) }
    var validityDays by remember(config) { mutableStateOf(config.listingValidityDays.toString()) }
    var testingBypassEnabled by remember(config) { mutableStateOf(config.testingBypassEnabled) }
    var vercelUrl by remember(config) { mutableStateOf(config.vercelBackendUrl) }
    var razorpayKey by remember(config) { mutableStateOf(config.razorpayKeyId) }
    var newAdminPin by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text("Admin Settings", style = MaterialTheme.typography.headlineSmall)
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Prisma Cloud Sync",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Badge(
                            containerColor = if (cloudSyncState.isConnectedToCloud) Color(0xFF1B5E20) else MaterialTheme.colorScheme.secondary,
                            contentColor = Color.White
                        ) {
                            Text(
                                text = if (cloudSyncState.isConnectedToCloud) "LIVE" else "LOCAL",
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                    Text(
                        text = cloudSyncState.statusBadge,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Button(
                        onClick = onSyncNow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("prisma_sync_now_button")
                    ) {
                        Text("Sync Now", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Backend & Payments", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    OutlinedTextField(
                        value = vercelUrl,
                        onValueChange = { vercelUrl = it },
                        label = { Text("Vercel Backend URL", maxLines = 1, softWrap = false) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = razorpayKey,
                        onValueChange = { razorpayKey = it },
                        label = { Text("Razorpay Key ID", maxLines = 1, softWrap = false) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text("Earning Model (₹)", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    OutlinedTextField(
                        value = ownerRegistrationFee,
                        onValueChange = { ownerRegistrationFee = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Seller Registration Fee (₹)", maxLines = 1, softWrap = false) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = buyerUnlockFee,
                        onValueChange = { buyerUnlockFee = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Buyer Unlock Fee (₹)", maxLines = 1, softWrap = false) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = validityDays,
                        onValueChange = { validityDays = it.filter { ch -> ch.isDigit() } },
                        label = { Text("Listing Validity (Days)", maxLines = 1, softWrap = false) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Testing Bypass Payment", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Allow instant bypass on ₹1,500 & ₹89 checkouts",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Switch(
                            checked = testingBypassEnabled,
                            onCheckedChange = { testingBypassEnabled = it }
                        )
                    }

                    Button(
                        onClick = {
                            onSaveConfig(
                                ownerRegistrationFee.toIntOrNull() ?: 1500,
                                buyerUnlockFee.toIntOrNull() ?: 89,
                                validityDays.toIntOrNull() ?: 60,
                                testingBypassEnabled,
                                vercelUrl,
                                razorpayKey
                            )
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("save_admin_config_button")
                    ) {
                        Icon(Icons.Default.Settings, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save Settings", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        item {
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Admin Security PIN", style = MaterialTheme.typography.titleLarge, maxLines = 1)
                    OutlinedTextField(
                        value = newAdminPin,
                        onValueChange = { newAdminPin = it },
                        label = { Text("New Admin PIN (Min 6 digits)", maxLines = 1, softWrap = false) },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        shape = RoundedCornerShape(14.dp),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                onUpdateAdminPin(newAdminPin)
                                if (newAdminPin.trim().length >= 6) newAdminPin = ""
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Update PIN", maxLines = 1, softWrap = false)
                        }
                        OutlinedButton(
                            onClick = onLockAdmin,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Lock Panel", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}
