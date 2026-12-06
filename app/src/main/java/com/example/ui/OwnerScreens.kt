package com.example.ui

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.AddBusiness
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.CurrencyRupee
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.PinDrop
import androidx.compose.material.icons.filled.SquareFoot
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import coil.compose.AsyncImage
import com.example.data.PaymentTransactionEntity
import com.example.data.PlatformConfigEntity
import com.example.data.PropertyCategories
import com.example.data.PropertyEntity
import com.example.data.SiteVisitEntity
import com.example.data.formatIndianRupees
import java.io.File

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

        if (allPayments.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Payments Yet",
                    subtitle = "Your live listing registration receipts will appear here after you publish a property."
                )
            }
        } else {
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
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "₹%,d".format(payment.totalAmountInr),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                softWrap = false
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
    onCompleteRazorpayPublish: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit
) {
    var showRazorpayCheckoutSheet by remember { mutableStateOf(false) }
    val minPhotosRequired = PropertyCategories.requiredMinPhotos(draft.propertyCategory)
    val context = LocalContext.current
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val file = pendingCameraFile
        if (success && file != null && file.exists() && file.length() > 0L) {
            val savedUri = Uri.fromFile(file).toString()
            val newCount = draft.capturedPhotoUris.size + 1
            onUpdateDraft {
                it.copy(capturedPhotoUris = it.capturedPhotoUris + savedUri)
            }
            onShowMessage("Camera photo #$newCount captured!")
        } else {
            file?.delete()
            onShowMessage("Camera photo cancelled.")
        }
        pendingCameraFile = null
    }

    fun launchCameraCapture() {
        try {
            val photosDir = File(context.filesDir, "property_photos").apply {
                if (!exists()) mkdirs()
            }
            val photoFile = File(photosDir, "hmt_prop_${System.currentTimeMillis()}.jpg")
            pendingCameraFile = photoFile
            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            takePictureLauncher.launch(contentUri)
        } catch (e: Exception) {
            onShowMessage("Unable to open camera: ${e.message ?: "Camera unavailable"}")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            onShowMessage("Camera permission is required to capture property photos.")
        }
    }

    fun requestCameraAndCapture() {
        val hasCameraPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (hasCameraPerm) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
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
                        Text("1. Basic Info", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        OutlinedTextField(
                            value = draft.title,
                            onValueChange = { v -> onUpdateDraft { it.copy(title = v) } },
                            label = { Text("Property Title *", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. 3 BHK House in Mahavirnagar", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("wizard_title_input"),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.projectTitle,
                            onValueChange = { v -> onUpdateDraft { it.copy(projectTitle = v) } },
                            label = { Text("Society / Building Name", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. Shantiniketan Park", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Apartment, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.ownerName,
                            onValueChange = { v -> onUpdateDraft { it.copy(ownerName = v) } },
                            label = { Text("Owner Full Name *", maxLines = 1, softWrap = false) },
                            placeholder = { Text("Enter owner name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("wizard_owner_name_input"),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.ownerPhone,
                            onValueChange = { v -> onUpdateDraft { it.copy(ownerPhone = v) } },
                            label = { Text("Owner Mobile (+91) *", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. +91 98XXXXXXXX", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth().testTag("wizard_owner_phone_input"),
                            singleLine = true
                        )
                        Text("For Sale or Rent", style = MaterialTheme.typography.titleMedium, maxLines = 1)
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

                        Text("Category", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PropertyCategories.ALL.forEach { cat ->
                                FilterChip(
                                    selected = draft.propertyCategory == cat,
                                    onClick = {
                                        val isNoBathDefault = cat == "Shops" ||
                                            cat == "Commercial spaces" ||
                                            cat == "Industrial properties" ||
                                            cat == "Plots and land"
                                        onUpdateDraft {
                                            it.copy(
                                                propertyCategory = cat,
                                                bathrooms = if (isNoBathDefault) 0 else if (it.bathrooms == 0) 2 else it.bathrooms
                                            )
                                        }
                                    },
                                    label = { Text(cat, maxLines = 1, softWrap = false) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = draft.description,
                            onValueChange = { v -> onUpdateDraft { it.copy(description = v) } },
                            label = { Text("Short Description", maxLines = 1, softWrap = false) },
                            placeholder = { Text("Key highlights of your property", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.Description, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    2 -> {
                        Text("2. Property Details", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        OutlinedTextField(
                            value = draft.areaSqFt,
                            onValueChange = { v -> onUpdateDraft { it.copy(areaSqFt = v.filter { ch -> ch.isDigit() }) } },
                            label = { Text("Area (sq. ft.) *", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. 1200", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.SquareFoot, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        if (PropertyCategories.requiresBedrooms(draft.propertyCategory)) {
                            Text("Bedrooms", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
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
                            Text("Bathrooms", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                listOf(0, 1, 2, 3, 4).forEach { bath ->
                                    FilterChip(
                                        selected = draft.bathrooms == bath,
                                        onClick = { onUpdateDraft { it.copy(bathrooms = bath) } },
                                        label = {
                                            Text(
                                                text = if (bath == 0) "0 (None)" else "$bath",
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        },
                                        modifier = Modifier.testTag("wizard_bathroom_chip_$bath")
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = draft.floorNumber,
                                onValueChange = { v -> onUpdateDraft { it.copy(floorNumber = v) } },
                                label = { Text("Floor", maxLines = 1, softWrap = false) },
                                placeholder = { Text("e.g. Ground Floor / 2nd Floor", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                leadingIcon = { Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )

                            Text("Furnishing", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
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
                            Text("Parking Available", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        }

                        Text("Facilities", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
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
                        Text("3. Price (₹)", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        val parsedRupees = draft.priceInRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L
                        OutlinedTextField(
                            value = draft.priceInRupees,
                            onValueChange = { v ->
                                onUpdateDraft { it.copy(priceInRupees = v.filter { ch -> ch.isDigit() }) }
                            },
                            label = {
                                Text(
                                    text = if (draft.listingMode == "RENT") "Monthly Rent (₹) *" else "Price (₹) *",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            },
                            placeholder = {
                                Text(
                                    text = if (draft.listingMode == "RENT") "e.g. 15000" else "e.g. 4500000",
                                    maxLines = 1
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.CurrencyRupee, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_price_inr_input"),
                            singleLine = true
                        )
                        if (parsedRupees > 0L) {
                            Text(
                                text = "Entered: ${formatIndianRupees(parsedRupees)}${if (draft.listingMode == "RENT") " / month" else ""}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (draft.listingMode == "RENT") {
                            OutlinedTextField(
                                value = draft.securityDepositRupees,
                                onValueChange = { v ->
                                    onUpdateDraft { it.copy(securityDepositRupees = v.filter { ch -> ch.isDigit() }) }
                                },
                                label = { Text("Security Deposit (₹)", maxLines = 1, softWrap = false) },
                                placeholder = { Text("e.g. 30000", maxLines = 1) },
                                leadingIcon = { Icon(Icons.Default.CurrencyRupee, contentDescription = null, modifier = Modifier.size(18.dp)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }

                        OutlinedTextField(
                            value = draft.maintenanceInr,
                            onValueChange = { v ->
                                onUpdateDraft { it.copy(maintenanceInr = v.filter { ch -> ch.isDigit() }) }
                            },
                            label = { Text("Maintenance (₹ / month)", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. 1000", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.CurrencyRupee, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = draft.isNegotiable,
                                onCheckedChange = { c -> onUpdateDraft { it.copy(isNegotiable = c) } }
                            )
                            Text("Price Negotiable", style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                        }
                    }

                    4 -> {
                        Text("4. Himmatnagar Address", style = MaterialTheme.typography.headlineSmall, maxLines = 1)
                        Text(
                            text = "City: Himmatnagar (383001)",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1
                        )

                        Text("Select Area", style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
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
                            label = { Text("Area / Locality", maxLines = 1, softWrap = false) },
                            placeholder = { Text("e.g. Mahavirnagar", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.fullAddress,
                            onValueChange = { v -> onUpdateDraft { it.copy(fullAddress = v) } },
                            label = { Text("Full Address", maxLines = 1, softWrap = false) },
                            placeholder = { Text("Plot / Shop No., Street, Landmark", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingIcon = { Icon(Icons.Default.PinDrop, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.pinCode,
                            onValueChange = { v -> onUpdateDraft { it.copy(pinCode = v.filter { ch -> ch.isDigit() }.take(6)) } },
                            label = { Text("PIN Code", maxLines = 1, softWrap = false) },
                            placeholder = { Text("383001", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = draft.reraId,
                            onValueChange = { v -> onUpdateDraft { it.copy(reraId = v) } },
                            label = { Text("RERA Number (Optional)", maxLines = 1, softWrap = false) },
                            placeholder = { Text("Optional", maxLines = 1) },
                            leadingIcon = { Icon(Icons.Default.Badge, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            shape = RoundedCornerShape(14.dp),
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
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pin Himmatnagar GPS", maxLines = 1, softWrap = false)
                        }
                    }

                    5 -> {
                        Text(
                            text = "5. Camera Photos (${draft.capturedPhotoUris.size}/$minPhotosRequired Min)",
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = if (minPhotosRequired == 2) {
                                "Camera only (no gallery): take at least 2 live photos of your shop."
                            } else {
                                "Camera only (no gallery): take at least 3 live photos of your property."
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = { requestCameraAndCapture() },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 52.dp)
                                .testTag("capture_camera_photo_btn")
                        ) {
                            Icon(Icons.Default.AddAPhoto, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Take Photo with Camera",
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (draft.capturedPhotoUris.isEmpty()) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "No camera photos taken yet. Tap 'Take Photo with Camera' above.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(14.dp)
                                )
                            }
                        }

                        draft.capturedPhotoUris.forEachIndexed { idx, photoUri ->
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    AsyncImage(
                                        model = photoUri,
                                        contentDescription = "Camera Photo ${idx + 1}",
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(60.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Camera Photo #${idx + 1}",
                                            style = MaterialTheme.typography.titleSmall,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (idx == 0) "Cover Image" else "Verified Live Capture",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    Row {
                                        if (idx > 0) {
                                            IconButton(
                                                onClick = {
                                                    val list = draft.capturedPhotoUris.toMutableList()
                                                    val tmp = list[idx - 1]
                                                    list[idx - 1] = list[idx]
                                                    list[idx] = tmp
                                                    onUpdateDraft { it.copy(capturedPhotoUris = list) }
                                                }
                                            ) {
                                                Icon(Icons.Default.ArrowUpward, contentDescription = "Move Up")
                                            }
                                        }
                                        if (idx < draft.capturedPhotoUris.lastIndex) {
                                            IconButton(
                                                onClick = {
                                                    val list = draft.capturedPhotoUris.toMutableList()
                                                    val tmp = list[idx + 1]
                                                    list[idx + 1] = list[idx]
                                                    list[idx] = tmp
                                                    onUpdateDraft { it.copy(capturedPhotoUris = list) }
                                                }
                                            ) {
                                                Icon(Icons.Default.ArrowDownward, contentDescription = "Move Down")
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                onUpdateDraft {
                                                    val list = it.capturedPhotoUris.toMutableList()
                                                    if (idx in list.indices) list.removeAt(idx)
                                                    it.copy(capturedPhotoUris = list)
                                                }
                                            }
                                        ) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete Photo",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (draft.capturedPhotoUris.size < minPhotosRequired) {
                            Text(
                                text = "Minimum $minPhotosRequired camera photos required for ${draft.propertyCategory}.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    6 -> {
                        Text("6. Preview", style = MaterialTheme.typography.headlineSmall)
                        val previewRupees = draft.priceInRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L
                        val formattedPreviewPrice = if (previewRupees > 0L) {
                            val base = formatIndianRupees(previewRupees)
                            if (draft.listingMode == "RENT") "$base / mo" else base
                        } else {
                            "Price not entered"
                        }
                        val bathSummary = if (draft.bathrooms == 0) "0 Bathrooms" else "${draft.bathrooms} Bathrooms"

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
                                if (draft.capturedPhotoUris.isNotEmpty()) {
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(draft.capturedPhotoUris) { uriStr ->
                                            AsyncImage(
                                                model = uriStr,
                                                contentDescription = "Captured Property Photo",
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 110.dp, height = 80.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = draft.title.ifBlank { "Untitled Property" },
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = "${draft.propertyCategory} • ${draft.areaSqFt} sq.ft • $bathSummary",
                                    style = MaterialTheme.typography.bodyLarge
                                )
                                Text(
                                    text = "${draft.locality}, ${draft.city}",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "$formattedPreviewPrice • ${draft.capturedPhotoUris.size} Camera Photos",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }

                    7 -> {
                        Text("7. Registration Fee", style = MaterialTheme.typography.headlineSmall)

                        val regFee = platformConfig.standardListingFeeInr
                        Card(
                            shape = RoundedCornerShape(16.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.primaryContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Owner Registration (${platformConfig.listingValidityDays} Days)",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "₹%,d".format(regFee),
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = "One-time fee to list for Sale or Rent. Your property goes live immediately on the Buyer side.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }

                        Button(
                            onClick = {
                                val enteredRupees = draft.priceInRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L
                                if (draft.title.isBlank()) {
                                    onShowMessage("Enter property title in Step 1.")
                                    onUpdateDraft { it.copy(currentStep = 1) }
                                } else if (draft.ownerName.isBlank() || draft.ownerPhone.isBlank()) {
                                    onShowMessage("Enter owner name & mobile in Step 1.")
                                    onUpdateDraft { it.copy(currentStep = 1) }
                                } else if (enteredRupees <= 0L) {
                                    onShowMessage("Enter property price in ₹ in Step 3.")
                                    onUpdateDraft { it.copy(currentStep = 3) }
                                } else if (draft.capturedPhotoUris.size < minPhotosRequired) {
                                    onShowMessage("Capture at least $minPhotosRequired camera photos in Step 5.")
                                    onUpdateDraft { it.copy(currentStep = 5) }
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
                            Text("Pay ₹$regFee & Publish", maxLines = 1, softWrap = false)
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
                                if (draft.currentStep == 3 && (draft.priceInRupees.filter { it.isDigit() }.toLongOrNull() ?: 0L) <= 0L) {
                                    onShowMessage("Please enter a valid price in ₹.")
                                } else if (draft.currentStep == 5 && draft.capturedPhotoUris.size < minPhotosRequired) {
                                    onShowMessage("Capture at least $minPhotosRequired camera photos for ${draft.propertyCategory}.")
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
        val regFee = platformConfig.standardListingFeeInr

        AlertDialog(
            onDismissRequest = { showRazorpayCheckoutSheet = false },
            title = { Text("Registration Payment", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(draft.title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Owner: ${draft.ownerName} • ${draft.ownerPhone}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Registration Fee", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            text = "₹%,d".format(regFee),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    if (platformConfig.testingBypassEnabled) {
                        Button(
                            onClick = {
                                showRazorpayCheckoutSheet = false
                                onCompleteRazorpayPublish(true)
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondary
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("owner_bypass_payment_btn")
                        ) {
                            Text("Bypass Payment (Testing Mode)", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRazorpayCheckoutSheet = false
                        onCompleteRazorpayPublish(false)
                    },
                    modifier = Modifier.testTag("razorpay_pay_now_confirm_btn")
                ) {
                    Text("Pay ₹$regFee", maxLines = 1, softWrap = false)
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
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 1
            )
        }

        if (properties.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Properties Listed Yet",
                    subtitle = "Tap the Post tab below to list your first live property in Himmatnagar."
                )
            }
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
