package com.example.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.PaymentTransactionEntity
import com.example.data.PlatformConfigEntity
import com.example.data.PropertyCategories
import com.example.data.PropertyEntity
import com.example.data.SiteVisitEntity

val STANDARD_AMENITIES = listOf(
    "Vaastu Compliant",
    "24x7 Security",
    "EV Charging",
    "Power Backup",
    "Lift",
    "Solar Roof",
    "Parking",
    "Fire Safety",
    "Gym"
)

val MANDATORY_ANGLE_PRESETS = listOf(
    "Front View",
    "Back View",
    "Left Side",
    "Right Side",
    "Living Room",
    "Bedroom / Hall",
    "Outside View"
)

@Composable
fun OwnerDashboardScreen(
    allProperties: List<PropertyEntity>,
    allVisits: List<SiteVisitEntity>,
    allPayments: List<PaymentTransactionEntity>,
    onStartAddProperty: () -> Unit,
    onOpenMyProperties: () -> Unit,
    onOpenVisitRequests: () -> Unit
) {
    val totalProps = allProperties.size
    val activeProps = allProperties.count { it.moderationStatus == "ACTIVE" }
    val pendingProps = allProperties.count { it.moderationStatus == "PENDING_APPROVAL" }
    val rejectedProps = allProperties.count { it.moderationStatus == "REJECTED" }
    val expiredProps = allProperties.count { it.moderationStatus == "EXPIRED" || it.moderationStatus == "DEACTIVATED" }
    val totalVisits = allVisits.size
    val confirmedVisits = allVisits.count { it.status == "Confirmed" }
    val totalSpentInr = allPayments.filter { it.status == "CAPTURED" }.sumOf { it.totalAmountInr }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("owner_dashboard_screen"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Owner Home",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Text(
                        text = "Post your property in Himmatnagar and manage visits.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Button(
                        onClick = onStartAddProperty,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 50.dp)
                            .testTag("owner_quick_add_property_btn")
                    ) {
                        Icon(Icons.Default.AddBusiness, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Post New Property", maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Overview", style = MaterialTheme.typography.titleLarge)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerKpiCard("Total", totalProps.toString(), Modifier.weight(1f))
                    OwnerKpiCard("Active", activeProps.toString(), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerKpiCard("Pending", pendingProps.toString(), Modifier.weight(1f))
                    OwnerKpiCard("Rejected", rejectedProps.toString(), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerKpiCard("Paused", expiredProps.toString(), Modifier.weight(1f))
                    OwnerKpiCard("Visits", totalVisits.toString(), Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OwnerKpiCard("Confirmed", confirmedVisits.toString(), Modifier.weight(1f))
                    OwnerKpiCard("Paid", "₹%,d".format(totalSpentInr), Modifier.weight(1f))
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Payments",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onOpenMyProperties) {
                    Text("My Listings", maxLines = 1, softWrap = false)
                }
            }
        }

        items(allPayments, key = { "pay_${it.id}" }) { payment ->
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
                            text = payment.propertyTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = payment.invoiceNumber,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "₹%,d".format(payment.totalAmountInr),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                        Badge(
                            containerColor = if (payment.status == "CAPTURED") Color(0xFF1B5E20) else MaterialTheme.colorScheme.error,
                            contentColor = Color.White
                        ) {
                            Text(
                                text = payment.status,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OwnerKpiCard(label: String, value: String, modifier: Modifier = Modifier) {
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
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OwnerAddPropertyWizardScreen(
    draft: OwnerWizardDraft,
    platformConfig: PlatformConfigEntity,
    onUpdateDraft: ((OwnerWizardDraft) -> OwnerWizardDraft) -> Unit,
    onCompleteRazorpayPublish: () -> Unit,
    onShowMessage: (String) -> Unit
) {
    var showRazorpayCheckoutSheet by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(6)
    ) { uris ->
        if (uris.isNotEmpty()) {
            val addedLabels = uris.mapIndexed { idx, _ ->
                "Photo #${draft.selectedPhotoAngles.size + idx + 1}"
            }
            onUpdateDraft {
                it.copy(selectedPhotoAngles = (it.selectedPhotoAngles + addedLabels).distinct())
            }
            onShowMessage("Added ${uris.size} photos.")
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("owner_wizard_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Card(
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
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
                    Text(
                        text = "Step ${draft.currentStep} of 7 • ${wizardStepTitle(draft.currentStep)}",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = "${(draft.currentStep * 100) / 7}%",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }
                LinearProgressIndicator(
                    progress = { draft.currentStep / 7f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(50))
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    (1..7).forEach { stepNum ->
                        val isCurrent = draft.currentStep == stepNum
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isCurrent) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.surface,
                            contentColor = if (isCurrent) Color.White else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onUpdateDraft { it.copy(currentStep = stepNum) } }
                        ) {
                            androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "$stepNum",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                when (draft.currentStep) {
                    1 -> {
                        Text("1. Basic Info", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(
                            value = draft.title,
                            onValueChange = { v -> onUpdateDraft { it.copy(title = v) } },
                            label = { Text("Property Title *") },
                            modifier = Modifier.fillMaxWidth().testTag("wizard_title_input"),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.projectTitle,
                            onValueChange = { v -> onUpdateDraft { it.copy(projectTitle = v) } },
                            label = { Text("Society / Building Name") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Text("For Sale or Rent", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            FilterChip(
                                selected = draft.listingMode == "BUY",
                                onClick = { onUpdateDraft { it.copy(listingMode = "BUY") } },
                                label = { Text("For Sale", maxLines = 1, softWrap = false) }
                            )
                            FilterChip(
                                selected = draft.listingMode == "RENT",
                                onClick = { onUpdateDraft { it.copy(listingMode = "RENT") } },
                                label = { Text("For Rent", maxLines = 1, softWrap = false) }
                            )
                        }

                        Text("Category", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PropertyCategories.ALL.forEach { cat ->
                                FilterChip(
                                    selected = draft.propertyCategory == cat,
                                    onClick = { onUpdateDraft { it.copy(propertyCategory = cat) } },
                                    label = { Text(cat, maxLines = 1, softWrap = false) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draft.description,
                            onValueChange = { v -> onUpdateDraft { it.copy(description = v) } },
                            label = { Text("Short Description") },
                            minLines = 2,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    2 -> {
                        Text("2. Property Details", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(
                            value = draft.areaSqFt,
                            onValueChange = { v -> onUpdateDraft { it.copy(areaSqFt = v) } },
                            label = { Text("Area (sq. ft.) *") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        if (PropertyCategories.requiresBedrooms(draft.propertyCategory)) {
                            Text("Bedrooms", style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 2, 3, 4, 5).forEach { b ->
                                    FilterChip(
                                        selected = draft.bedrooms == b,
                                        onClick = { onUpdateDraft { it.copy(bedrooms = b) } },
                                        label = { Text("$b BHK", maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }

                        if (!PropertyCategories.isPlotOrLand(draft.propertyCategory)) {
                            Text("Bathrooms", style = MaterialTheme.typography.titleMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(1, 2, 3, 4).forEach { bath ->
                                    FilterChip(
                                        selected = draft.bathrooms == bath,
                                        onClick = { onUpdateDraft { it.copy(bathrooms = bath) } },
                                        label = { Text("$bath", maxLines = 1, softWrap = false) }
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = draft.floorNumber,
                                onValueChange = { v -> onUpdateDraft { it.copy(floorNumber = v) } },
                                label = { Text("Floor") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )

                            Text("Furnishing", style = MaterialTheme.typography.titleMedium)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Unfurnished", "Semi-Furnished", "Fully Furnished").forEach { f ->
                                    FilterChip(
                                        selected = draft.furnishingStatus == f,
                                        onClick = { onUpdateDraft { it.copy(furnishingStatus = f) } },
                                        label = { Text(f, maxLines = 1, softWrap = false) }
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draft.parkingAvailable,
                                onCheckedChange = { c -> onUpdateDraft { it.copy(parkingAvailable = c) } }
                            )
                            Text("Parking Available", style = MaterialTheme.typography.bodyLarge)
                        }

                        Text("Facilities", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            STANDARD_AMENITIES.forEach { amenity ->
                                val selected = draft.selectedAmenities.contains(amenity)
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        onUpdateDraft {
                                            val updated = if (selected) it.selectedAmenities - amenity
                                            else it.selectedAmenities + amenity
                                            it.copy(selectedAmenities = updated)
                                        }
                                    },
                                    label = { Text(amenity, maxLines = 1, softWrap = false) }
                                )
                            }
                        }
                    }

                    3 -> {
                        Text("3. Price (₹)", style = MaterialTheme.typography.headlineSmall)
                        OutlinedTextField(
                            value = draft.priceInLakhs,
                            onValueChange = { v -> onUpdateDraft { it.copy(priceInLakhs = v) } },
                            label = {
                                Text(if (draft.listingMode == "RENT") "Monthly Rent (Lakhs ₹)" else "Price (Lakhs ₹)")
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        if (draft.listingMode == "RENT") {
                            OutlinedTextField(
                                value = draft.securityDepositLakhs,
                                onValueChange = { v -> onUpdateDraft { it.copy(securityDepositLakhs = v) } },
                                label = { Text("Deposit (Lakhs ₹)") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }

                        OutlinedTextField(
                            value = draft.maintenanceInr,
                            onValueChange = { v -> onUpdateDraft { it.copy(maintenanceInr = v) } },
                            label = { Text("Maintenance (₹/month)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draft.isNegotiable,
                                onCheckedChange = { c -> onUpdateDraft { it.copy(isNegotiable = c) } }
                            )
                            Text("Price Negotiable", style = MaterialTheme.typography.bodyLarge)
                        }
                    }

                    4 -> {
                        Text("4. Himmatnagar Address", style = MaterialTheme.typography.headlineSmall)
                        Text(
                            text = "City: Himmatnagar (383001)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )

                        Text("Select Area", style = MaterialTheme.typography.titleMedium)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            com.example.data.HimmatnagarRegions.HIMMATNAGAR_LOCALITIES
                                .filter { it != "All Himmatnagar Areas" }
                                .forEach { loc ->
                                    FilterChip(
                                        selected = draft.locality == loc,
                                        onClick = {
                                            onUpdateDraft {
                                                it.copy(
                                                    city = com.example.data.HimmatnagarRegions.ACTIVE_CITY,
                                                    locality = loc
                                                )
                                            }
                                        },
                                        label = { Text(loc, maxLines = 1, softWrap = false) }
                                    )
                                }
                        }

                        OutlinedTextField(
                            value = draft.locality,
                            onValueChange = { v -> onUpdateDraft { it.copy(locality = v) } },
                            label = { Text("Area / Locality") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.fullAddress,
                            onValueChange = { v -> onUpdateDraft { it.copy(fullAddress = v) } },
                            label = { Text("Full Address") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.pinCode,
                            onValueChange = { v -> onUpdateDraft { it.copy(pinCode = v) } },
                            label = { Text("PIN Code") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.reraId,
                            onValueChange = { v -> onUpdateDraft { it.copy(reraId = v) } },
                            label = { Text("RERA Number") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        Button(
                            onClick = {
                                onUpdateDraft {
                                    it.copy(
                                        city = "Himmatnagar",
                                        latitude = 23.5969,
                                        longitude = 72.9698
                                    )
                                }
                                onShowMessage("Location pinned in ${draft.locality}, Himmatnagar.")
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pin Himmatnagar GPS", maxLines = 1, softWrap = false)
                        }
                    }

                    5 -> {
                        Text(
                            text = "5. Photos (${draft.selectedPhotoAngles.size}/3 Min)",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = "Add at least 3 property photos.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    photoPickerLauncher.launch(
                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                    )
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Gallery", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = {
                                    val nextAngle = MANDATORY_ANGLE_PRESETS.firstOrNull {
                                        !draft.selectedPhotoAngles.contains(it)
                                    } ?: "Photo #${draft.selectedPhotoAngles.size + 1}"
                                    onUpdateDraft {
                                        it.copy(selectedPhotoAngles = it.selectedPhotoAngles + nextAngle)
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Add Photo", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            MANDATORY_ANGLE_PRESETS.forEach { preset ->
                                val included = draft.selectedPhotoAngles.contains(preset)
                                FilterChip(
                                    selected = included,
                                    onClick = {
                                        onUpdateDraft {
                                            val updated = if (included) it.selectedPhotoAngles - preset
                                            else it.selectedPhotoAngles + preset
                                            it.copy(selectedPhotoAngles = updated)
                                        }
                                    },
                                    label = { Text(preset, maxLines = 1, softWrap = false) }
                                )
                            }
                        }

                        draft.selectedPhotoAngles.forEachIndexed { idx, angleLabel ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${idx + 1}. $angleLabel",
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Row {
                                        if (idx > 0) {
                                            IconButton(
                                                onClick = {
                                                    val list = draft.selectedPhotoAngles.toMutableList()
                                                    val tmp = list[idx - 1]
                                                    list[idx - 1] = list[idx]
                                                    list[idx] = tmp
                                                    onUpdateDraft { it.copy(selectedPhotoAngles = list) }
                                                }
                                            ) {
                                                Icon(Icons.Default.ArrowUpward, contentDescription = "Move Up")
                                            }
                                        }
                                        if (idx < draft.selectedPhotoAngles.lastIndex) {
                                            IconButton(
                                                onClick = {
                                                    val list = draft.selectedPhotoAngles.toMutableList()
                                                    val tmp = list[idx + 1]
                                                    list[idx + 1] = list[idx]
                                                    list[idx] = tmp
                                                    onUpdateDraft { it.copy(selectedPhotoAngles = list) }
                                                }
                                            ) {
                                                Icon(Icons.Default.ArrowDownward, contentDescription = "Move Down")
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                onUpdateDraft {
                                                    it.copy(selectedPhotoAngles = it.selectedPhotoAngles - angleLabel)
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (draft.selectedPhotoAngles.size < 3) {
                            Text(
                                text = "Minimum 3 photos required.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    6 -> {
                        Text("6. Preview", style = MaterialTheme.typography.headlineSmall)
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = draft.title.ifBlank { "Untitled Property" },
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "${draft.propertyCategory} • ${draft.areaSqFt} sq.ft",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "${draft.locality}, ${draft.city}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "₹${draft.priceInLakhs} Lakhs • ${draft.selectedPhotoAngles.size} Photos",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    7 -> {
                        Text("7. Plan & Pay", style = MaterialTheme.typography.headlineSmall)

                        val plans = listOf(
                            "Standard (${platformConfig.listingValidityDays} Days)" to platformConfig.standardListingFeeInr,
                            "Featured (90 Days)" to platformConfig.featuredListingFeeInr
                        )

                        plans.forEach { (planName, fee) ->
                            val selected = draft.selectedPlanType.startsWith(planName.substringBefore(" "))
                            Card(
                                shape = RoundedCornerShape(16.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onUpdateDraft { it.copy(selectedPlanType = planName) }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = planName,
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "₹$fee",
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draft.applyPromoCode,
                                onCheckedChange = { c -> onUpdateDraft { it.copy(applyPromoCode = c) } }
                            )
                            Text(
                                text = "Use ${platformConfig.promoCode} (${platformConfig.promoDiscountPercent}% Off)",
                                style = MaterialTheme.typography.bodyLarge
                            )
                        }

                        Button(
                            onClick = {
                                if (draft.selectedPhotoAngles.size < 3) {
                                    onShowMessage("Add at least 3 photos in Step 5.")
                                    onUpdateDraft { it.copy(currentStep = 5) }
                                } else if (draft.title.isBlank()) {
                                    onShowMessage("Enter property title in Step 1.")
                                    onUpdateDraft { it.copy(currentStep = 1) }
                                } else {
                                    showRazorpayCheckoutSheet = true
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("open_razorpay_checkout_btn"),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary
                            )
                        ) {
                            Icon(Icons.Default.Payment, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pay & Publish", maxLines = 1, softWrap = false)
                        }
                    }
                }

                // Bottom Wizard Back / Next Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (draft.currentStep > 1) {
                        OutlinedButton(
                            onClick = {
                                onUpdateDraft { it.copy(currentStep = (it.currentStep - 1).coerceAtLeast(1)) }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text("Back", maxLines = 1, softWrap = false)
                        }
                    }
                    if (draft.currentStep < 7) {
                        Button(
                            onClick = {
                                if (draft.currentStep == 5 && draft.selectedPhotoAngles.size < 3) {
                                    onShowMessage("Minimum 3 photos required.")
                                } else {
                                    onUpdateDraft { it.copy(currentStep = (it.currentStep + 1).coerceAtMost(7)) }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("wizard_next_step_btn")
                        ) {
                            Text("Next", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }

    if (showRazorpayCheckoutSheet) {
        val rawFee = if (draft.selectedPlanType.contains("Featured")) {
            platformConfig.featuredListingFeeInr
        } else {
            platformConfig.standardListingFeeInr
        }
        val discountedBase = if (draft.applyPromoCode) {
            (rawFee * (100 - platformConfig.promoDiscountPercent)) / 100
        } else {
            rawFee
        }
        val gst = (discountedBase * 0.18).toInt()
        val totalPayable = discountedBase + gst

        AlertDialog(
            onDismissRequest = { showRazorpayCheckoutSheet = false },
            title = { Text("Razorpay Payment", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(draft.title, style = MaterialTheme.typography.titleMedium)
                    HorizontalDivider()
                    Text("Fee: ₹$discountedBase", style = MaterialTheme.typography.bodyLarge)
                    Text("GST (18%): ₹$gst", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = "Total: ₹$totalPayable",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRazorpayCheckoutSheet = false
                        onCompleteRazorpayPublish()
                    },
                    modifier = Modifier.testTag("razorpay_pay_now_confirm_btn")
                ) {
                    Text("Pay ₹$totalPayable", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRazorpayCheckoutSheet = false }) {
                    Text("Cancel", maxLines = 1, softWrap = false)
                }
            }
        )
    }
}

private fun wizardStepTitle(step: Int): String = when (step) {
    1 -> "Info"
    2 -> "Details"
    3 -> "Price"
    4 -> "Address"
    5 -> "Photos"
    6 -> "Preview"
    else -> "Pay"
}

@Composable
fun OwnerMyPropertiesScreen(
    properties: List<PropertyEntity>,
    onEditProperty: (PropertyEntity) -> Unit,
    onToggleDeactivate: (PropertyEntity) -> Unit,
    onRenewProperty: (PropertyEntity) -> Unit,
    onUpgradeFeatured: (PropertyEntity) -> Unit,
    onDeleteProperty: (PropertyEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "My Listings (${properties.size})",
                style = MaterialTheme.typography.headlineSmall
            )
        }

        items(properties, key = { "owner_prop_${it.id}" }) { property ->
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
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
                            contentColor = Color.White
                        ) {
                            Text(
                                text = property.moderationStatus,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                        Text(
                            text = property.formattedPrice(),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )
                    }

                    Text(
                        text = property.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${property.locality}, ${property.city}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onEditProperty(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Edit", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = { onUpgradeFeatured(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Star, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = if (property.isFeatured) "Featured" else "Boost",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { onToggleDeactivate(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Text(
                                text = if (property.moderationStatus == "ACTIVE") "Pause" else "Activate",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { onDeleteProperty(property) },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            )
                        ) {
                            Text("Delete", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun OwnerBookingsManagementScreen(
    visits: List<SiteVisitEntity>,
    onAcceptVisit: (SiteVisitEntity) -> Unit,
    onRejectVisit: (SiteVisitEntity) -> Unit,
    onCompleteVisit: (SiteVisitEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Visit Requests (${visits.size})",
                style = MaterialTheme.typography.headlineSmall
            )
        }

        if (visits.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Visit Requests",
                    subtitle = "New buyer visit requests will appear here."
                )
            }
        } else {
            items(visits, key = { "owner_visit_${it.id}" }) { visit ->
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
                                containerColor = when (visit.status) {
                                    "Confirmed" -> Color(0xFF1B5E20)
                                    "Rejected", "Cancelled" -> MaterialTheme.colorScheme.error
                                    else -> MaterialTheme.colorScheme.secondary
                                },
                                contentColor = Color.White
                            ) {
                                Text(
                                    text = visit.status.uppercase(),
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                )
                            }
                            Text(
                                text = visit.visitorAlias,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = visit.propertyTitle,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${visit.visitDate} • ${visit.timeSlot}",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = { onAcceptVisit(visit) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text("Confirm", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = { onRejectVisit(visit) },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                )
                            ) {
                                Text("Decline", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                            }
                            if (visit.status == "Confirmed") {
                                OutlinedButton(
                                    onClick = { onCompleteVisit(visit) },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Done", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
