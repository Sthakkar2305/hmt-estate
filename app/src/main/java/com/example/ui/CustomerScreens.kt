package com.example.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.HimmatnagarRegions
import com.example.data.PropertyCategories
import com.example.data.PropertyEntity
import com.example.data.SiteVisitEntity

val INDIAN_CITIES = HimmatnagarRegions.ALL_SELECTABLE_CITIES

@Composable
fun CustomerHomeScreen(
    properties: List<PropertyEntity>,
    filterState: PropertyFilterState,
    onUpdateFilter: ((PropertyFilterState) -> PropertyFilterState) -> Unit,
    onSelectProperty: (PropertyEntity) -> Unit,
    onToggleFavorite: (PropertyEntity) -> Unit,
    onNavigateToExplore: () -> Unit
) {
    val featuredList = remember(properties) { properties.filter { it.isFeatured } }
    val isLiveCity = HimmatnagarRegions.isCityLive(filterState.selectedCity)

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("customer_home_list"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Clean Hero Search Banner
        item {
            Card(
                shape = RoundedCornerShape(22.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_hero_vastum_1796299280524),
                        contentDescription = "Himmatnagar Homes",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(215.dp)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(215.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color(0x77000000),
                                        Color(0xDD000000)
                                    )
                                )
                            )
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Badge(
                                containerColor = MaterialTheme.colorScheme.secondary,
                                contentColor = Color.White,
                                modifier = Modifier.weight(1f, fill = false)
                            ) {
                                Text(
                                    text = "HIMMATNAGAR",
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .background(Color.White.copy(alpha = 0.22f))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                listOf("ALL" to "All", "BUY" to "Buy", "RENT" to "Rent").forEach { (code, label) ->
                                    val active = filterState.listingMode == code
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .background(
                                                if (active) MaterialTheme.colorScheme.secondary
                                                else Color.Transparent
                                            )
                                            .clickable {
                                                onUpdateFilter { it.copy(listingMode = code) }
                                            }
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                            .testTag("mode_toggle_$code")
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = Color.White,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = "Find Property in Himmatnagar",
                            style = MaterialTheme.typography.titleLarge,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            OutlinedTextField(
                                value = filterState.searchQuery,
                                onValueChange = { q ->
                                    onUpdateFilter { it.copy(searchQuery = q) }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Search,
                                        contentDescription = "Search"
                                    )
                                },
                                placeholder = {
                                    Text(
                                        text = "Search Mahavirnagar, Sahakari Jin...",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("home_search_input")
                            )
                        }
                    }
                }
            }
        }

        // 2. City Selector (Himmatnagar Live + Gujarat Cities Coming Soon)
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "City",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onNavigateToExplore) {
                        Text("Map & Filters", maxLines = 1, softWrap = false)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(INDIAN_CITIES) { city ->
                        val isHimmatnagar = HimmatnagarRegions.isCityLive(city)
                        FilterChip(
                            selected = filterState.selectedCity == city,
                            onClick = { onUpdateFilter { it.copy(selectedCity = city) } },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (isHimmatnagar) "$city • Live" else "$city • Soon",
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        )
                    }
                }
            }
        }

        if (!isLiveCity) {
            item {
                GujaratCityComingSoonCard(
                    cityName = filterState.selectedCity,
                    onReturnToHimmatnagar = {
                        onUpdateFilter {
                            it.copy(
                                selectedCity = HimmatnagarRegions.ACTIVE_CITY,
                                selectedLocality = "All Himmatnagar Areas"
                            )
                        }
                    }
                )
            }
        } else {
            // 3. Himmatnagar Areas
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Area",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(HimmatnagarRegions.HIMMATNAGAR_LOCALITIES) { locality ->
                            val shortLabel = if (locality == "All Himmatnagar Areas") "All Areas" else locality
                            FilterChip(
                                selected = filterState.selectedLocality == locality,
                                onClick = { onUpdateFilter { it.copy(selectedLocality = locality) } },
                                label = {
                                    Text(
                                        text = shortLabel,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // 4. Property Categories
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Property Type",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        item {
                            FilterChip(
                                selected = filterState.selectedCategory == "All Categories",
                                onClick = { onUpdateFilter { it.copy(selectedCategory = "All Categories") } },
                                label = { Text("All", maxLines = 1, softWrap = false) }
                            )
                        }
                        items(PropertyCategories.ALL) { category ->
                            FilterChip(
                                selected = filterState.selectedCategory == category,
                                onClick = { onUpdateFilter { it.copy(selectedCategory = category) } },
                                label = { Text(category, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }

            // 5. Featured Properties
            if (featuredList.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Default.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.tertiary,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Featured",
                                style = MaterialTheme.typography.titleLarge,
                                maxLines = 1
                            )
                        }
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            items(featuredList, key = { "feat_${it.id}" }) { prop ->
                                FeaturedSpotlightCard(
                                    property = prop,
                                    onClick = { onSelectProperty(prop) },
                                    onToggleFavorite = { onToggleFavorite(prop) }
                                )
                            }
                        }
                    }
                }
            }

            // 6. All Properties Header
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Properties (${properties.size})",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    AssistChip(
                        onClick = {
                            onUpdateFilter {
                                val nextIdx = (SortOption.entries.indexOf(it.sortOption) + 1) % SortOption.entries.size
                                it.copy(sortOption = SortOption.entries[nextIdx])
                            }
                        },
                        label = {
                            Text(
                                text = filterState.sortOption.label,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }

            // 7. Property Cards
            if (properties.isEmpty()) {
                item {
                    EmptyMarketplaceState(
                        title = "No Properties Found",
                        subtitle = "Select 'All Areas' or reset filters."
                    )
                }
            } else {
                items(properties, key = { it.id }) { property ->
                    PropertyMarketplaceCard(
                        property = property,
                        onClick = { onSelectProperty(property) },
                        onToggleFavorite = { onToggleFavorite(property) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GujaratCityComingSoonCard(
    cityName: String,
    onReturnToHimmatnagar: () -> Unit
) {
    var waitlistPhone by remember { mutableStateOf("") }
    var subscribed by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("coming_soon_city_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Badge(
                containerColor = MaterialTheme.colorScheme.secondary,
                contentColor = Color.White
            ) {
                Text(
                    text = "COMING SOON",
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Text(
                text = "$cityName Launching Soon",
                style = MaterialTheme.typography.headlineSmall
            )

            Text(
                text = "Currently active only in Himmatnagar (383001).",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (subscribed) {
                Text(
                    text = "Saved! We will notify you when $cityName opens.",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                OutlinedTextField(
                    value = waitlistPhone,
                    onValueChange = { waitlistPhone = it },
                    label = { Text("Mobile or Email") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { subscribed = true },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 50.dp)
                ) {
                    Text("Notify Me", maxLines = 1, softWrap = false)
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                HimmatnagarRegions.COMING_SOON_GUJARAT_CITIES.forEach { city ->
                    AssistChip(
                        onClick = {},
                        label = { Text(city, maxLines = 1, softWrap = false) }
                    )
                }
            }

            Button(
                onClick = onReturnToHimmatnagar,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.secondary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 50.dp)
                    .testTag("return_to_himmatnagar_btn")
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Go to Himmatnagar", maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
fun FeaturedSpotlightCard(
    property: PropertyEntity,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier
            .width(280.dp)
            .clickable { onClick() }
    ) {
        Column {
            Box(modifier = Modifier.height(145.dp)) {
                Image(
                    painter = painterResource(id = property.drawableResId()),
                    contentDescription = property.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Badge(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = Color.White,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = if (property.listingMode == "RENT") "RENT" else "BUY",
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = if (property.isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Save",
                        tint = if (property.isSaved) Color(0xFFFF5252) else Color.White
                    )
                }
            }
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = property.formattedPrice(),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = property.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = property.locality,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${property.carpetAreaSqFt} sq.ft",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
fun PropertyMarketplaceCard(
    property: PropertyEntity,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit
) {
    ElevatedCard(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .testTag("property_card_${property.id}")
    ) {
        Column {
            Box(modifier = Modifier.height(185.dp)) {
                Image(
                    painter = painterResource(id = property.drawableResId()),
                    contentDescription = property.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color(0xAA000000))
                            )
                        )
                )

                Row(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Badge(
                        containerColor = if (property.listingMode == "RENT") {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        contentColor = Color.White
                    ) {
                        Text(
                            text = if (property.listingMode == "RENT") "FOR RENT" else "FOR SALE",
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    if (property.isVerified) {
                        Badge(
                            containerColor = Color(0xFF1B5E20),
                            contentColor = Color.White
                        ) {
                            Text(
                                text = "VERIFIED",
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onToggleFavorite,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .testTag("fav_button_${property.id}")
                ) {
                    Icon(
                        imageVector = if (property.isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Save",
                        tint = if (property.isSaved) Color(0xFFFF5252) else Color.White
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = property.formattedPrice(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Badge(
                        containerColor = Color.Black.copy(alpha = 0.65f),
                        contentColor = Color.White
                    ) {
                        Text(
                            text = "${property.galleryDrawables().size} Photos",
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = property.title,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = property.propertyType,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${property.carpetAreaSqFt} sq.ft",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${property.locality}, ${property.city}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomerExploreAndMapScreen(
    properties: List<PropertyEntity>,
    filterState: PropertyFilterState,
    onUpdateFilter: ((PropertyFilterState) -> PropertyFilterState) -> Unit,
    onResetFilters: () -> Unit,
    onSelectProperty: (PropertyEntity) -> Unit,
    onToggleFavorite: (PropertyEntity) -> Unit
) {
    var showMapView by remember { mutableStateOf(false) }
    var showFilterModal by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Row 1: Full-width Search Bar (never squished on narrow phones)
        OutlinedTextField(
            value = filterState.searchQuery,
            onValueChange = { q -> onUpdateFilter { it.copy(searchQuery = q) } },
            placeholder = {
                Text(
                    text = "Search Himmatnagar area or title...",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        // Row 2: Clean 50/50 Filters and Map Toggle Buttons (always single line)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = { showFilterModal = true },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("open_filters_button")
            ) {
                Icon(Icons.Default.FilterList, contentDescription = "Filters", modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Filters", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(
                onClick = { showMapView = !showMapView },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("toggle_map_button")
            ) {
                Icon(Icons.Default.Map, contentDescription = "Map View", modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (showMapView) "Show List" else "Show Map", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }

        // Row 3: Quick Sort & Filter Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SortOption.entries.forEach { sort ->
                FilterChip(
                    selected = filterState.sortOption == sort,
                    onClick = { onUpdateFilter { it.copy(sortOption = sort) } },
                    label = { Text(sort.label, maxLines = 1, softWrap = false) }
                )
            }
            FilterChip(
                selected = filterState.verifiedOnly,
                onClick = { onUpdateFilter { it.copy(verifiedOnly = !it.verifiedOnly) } },
                label = { Text("Verified", maxLines = 1, softWrap = false) }
            )
            FilterChip(
                selected = filterState.featuredOnly,
                onClick = { onUpdateFilter { it.copy(featuredOnly = !it.featuredOnly) } },
                label = { Text("Featured", maxLines = 1, softWrap = false) }
            )
        }

        if (!HimmatnagarRegions.isCityLive(filterState.selectedCity)) {
            GujaratCityComingSoonCard(
                cityName = filterState.selectedCity,
                onReturnToHimmatnagar = {
                    onUpdateFilter {
                        it.copy(
                            selectedCity = HimmatnagarRegions.ACTIVE_CITY,
                            selectedLocality = "All Himmatnagar Areas"
                        )
                    }
                }
            )
        } else if (showMapView) {
            InteractiveGujaratPropertyMap(
                properties = properties,
                onSelectProperty = onSelectProperty
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(properties, key = { it.id }) { prop ->
                    PropertyMarketplaceCard(
                        property = prop,
                        onClick = { onSelectProperty(prop) },
                        onToggleFavorite = { onToggleFavorite(prop) }
                    )
                }
            }
        }
    }

    if (showFilterModal) {
        AlertDialog(
            onDismissRequest = { showFilterModal = false },
            title = { Text("Filters", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(410.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Buy or Rent", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ALL" to "All", "BUY" to "Buy", "RENT" to "Rent").forEach { (code, label) ->
                            FilterChip(
                                selected = filterState.listingMode == code,
                                onClick = { onUpdateFilter { it.copy(listingMode = code) } },
                                label = { Text(label, maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    Text("Area", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        HimmatnagarRegions.HIMMATNAGAR_LOCALITIES.forEach { loc ->
                            val label = if (loc == "All Himmatnagar Areas") "All Areas" else loc
                            FilterChip(
                                selected = filterState.selectedLocality == loc,
                                onClick = { onUpdateFilter { it.copy(selectedLocality = loc) } },
                                label = { Text(label, maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    Text("City", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        INDIAN_CITIES.forEach { city ->
                            FilterChip(
                                selected = filterState.selectedCity == city,
                                onClick = { onUpdateFilter { it.copy(selectedCity = city) } },
                                label = {
                                    Text(
                                        text = if (HimmatnagarRegions.isCityLive(city)) "$city (Live)" else "$city (Soon)",
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            )
                        }
                    }

                    Text(
                        text = "Max Budget: ₹${filterState.maxPriceLakhs.toInt()} Lakhs",
                        style = MaterialTheme.typography.titleMedium
                    )
                    Slider(
                        value = filterState.maxPriceLakhs,
                        onValueChange = { v -> onUpdateFilter { it.copy(maxPriceLakhs = v) } },
                        valueRange = 5f..500f
                    )

                    Text("Bedrooms", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(null to "Any", 2 to "2 BHK", 3 to "3 BHK", 4 to "4+ BHK").forEach { (beds, label) ->
                            FilterChip(
                                selected = filterState.selectedBedrooms == beds,
                                onClick = { onUpdateFilter { it.copy(selectedBedrooms = beds) } },
                                label = { Text(label, maxLines = 1, softWrap = false) }
                            )
                        }
                    }

                    Text("Furnishing", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Any", "Fully Furnished", "Semi-Furnished", "Unfurnished").forEach { furn ->
                            FilterChip(
                                selected = filterState.furnishingStatus == furn,
                                onClick = { onUpdateFilter { it.copy(furnishingStatus = furn) } },
                                label = { Text(furn, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { showFilterModal = false }) {
                    Text("Apply (${properties.size})", maxLines = 1, softWrap = false)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        onResetFilters()
                        showFilterModal = false
                    }
                ) {
                    Text("Reset", maxLines = 1, softWrap = false)
                }
            }
        )
    }
}

@Composable
fun InteractiveGujaratPropertyMap(
    properties: List<PropertyEntity>,
    onSelectProperty: (PropertyEntity) -> Unit
) {
    var highlightedProperty by remember(properties) { mutableStateOf(properties.firstOrNull()) }

    Card(
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Himmatnagar Map",
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFFE6EFEA))
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val gridStep = 48.dp.toPx()
                    var x = 0f
                    while (x < size.width) {
                        drawLine(
                            color = Color(0xFFC8DBD1),
                            start = Offset(x, 0f),
                            end = Offset(x, size.height),
                            strokeWidth = 1.5f
                        )
                        x += gridStep
                    }
                    var y = 0f
                    while (y < size.height) {
                        drawLine(
                            color = Color(0xFFC8DBD1),
                            start = Offset(0f, y),
                            end = Offset(size.width, y),
                            strokeWidth = 1.5f
                        )
                        y += gridStep
                    }
                    drawLine(
                        color = Color(0xFF0F3D3E),
                        start = Offset(size.width * 0.15f, size.height * 0.1f),
                        end = Offset(size.width * 0.85f, size.height * 0.9f),
                        strokeWidth = 6f
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.SpaceEvenly
                ) {
                    properties.take(5).forEach { prop ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (highlightedProperty?.id == prop.id) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.clickable { highlightedProperty = prop }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.LocationOn,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "${prop.locality} • ${prop.formattedPrice()}",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            highlightedProperty?.let { selected ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = selected.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${selected.locality}, ${selected.city}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(onClick = { onSelectProperty(selected) }) {
                            Text("Open", maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PropertyDetailModalScreen(
    property: PropertyEntity,
    similarProperties: List<PropertyEntity>,
    onBack: () -> Unit,
    onToggleFavorite: (PropertyEntity) -> Unit,
    onBookVisit: (String, String, String, String) -> Unit,
    onSelectSimilar: (PropertyEntity) -> Unit
) {
    val gallery = remember(property) { property.galleryDrawables() }
    var activePhotoIndex by remember { mutableIntStateOf(0) }
    var showFullGalleryDialog by remember { mutableStateOf(false) }
    var showBookingDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .testTag("property_detail_screen")
    ) {
        // 1. Photo Gallery Header
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
        ) {
            val currentPair = gallery.getOrElse(activePhotoIndex) { gallery.first() }
            Image(
                painter = painterResource(id = currentPair.second),
                contentDescription = currentPair.first,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .clickable { showFullGalleryDialog = true }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0x88000000), Color.Transparent, Color(0xBB000000))
                        )
                    )
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                        .testTag("detail_back_button")
                ) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White
                    )
                }

                IconButton(
                    onClick = { onToggleFavorite(property) },
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f))
                ) {
                    Icon(
                        imageVector = if (property.isSaved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        contentDescription = "Save",
                        tint = if (property.isSaved) Color(0xFFFF5252) else Color.White
                    )
                }
            }

            LazyRow(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(gallery.size) { idx ->
                    val (angleName, _) = gallery[idx]
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (activePhotoIndex == idx) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            Color.Black.copy(alpha = 0.65f)
                        },
                        contentColor = Color.White,
                        modifier = Modifier.clickable { activePhotoIndex = idx }
                    ) {
                        Text(
                            text = "${idx + 1}. ${angleName.substringBefore(" (")}",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = property.formattedPrice(),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = property.pricePerSqFt(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Badge(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Verified,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("RERA", maxLines = 1, softWrap = false)
                    }
                }
            }

            Text(
                text = property.title,
                style = MaterialTheme.typography.headlineSmall
            )
            Text(
                text = "${property.locality}, ${property.city} - ${property.pinCode}",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            // Prominent BOOK A VISIT Card
            Card(
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer
                )
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Safe Guided Visit",
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "Phone numbers stay private. Book a visit online.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Button(
                        onClick = { showBookingDialog = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 52.dp)
                            .testTag("book_a_visit_cta_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondary
                        )
                    ) {
                        Icon(Icons.Default.CalendarMonth, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "BOOK A VISIT",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            // Clean 2-column Specs
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("Details", style = MaterialTheme.typography.titleLarge)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SpecColumn("Type", property.propertyType, Modifier.weight(1f))
                        SpecColumn("Area", "${property.carpetAreaSqFt} sq.ft", Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SpecColumn("Size", property.bhkConfig, Modifier.weight(1f))
                        SpecColumn("Furnishing", property.furnishingStatus, Modifier.weight(1f))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SpecColumn("Facing", property.facingDirection, Modifier.weight(1f))
                        SpecColumn("Maintenance", "₹${property.maintenancePerMonth}/mo", Modifier.weight(1f))
                    }
                }
            }

            // Highlights
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("About Property", style = MaterialTheme.typography.titleLarge)
                    Text(
                        text = property.highlights,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            // Amenities
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Facilities", style = MaterialTheme.typography.titleLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        property.amenitiesList().forEach { amenity ->
                            AssistChip(
                                onClick = {},
                                leadingIcon = {
                                    Icon(
                                        Icons.Default.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                },
                                label = { Text(amenity, maxLines = 1, softWrap = false) }
                            )
                        }
                    }
                }
            }

            // Address
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.LocationOn,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Address", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        text = "${property.fullAddress.ifBlank { property.locality }}, ${property.city} - ${property.pinCode}",
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }

            if (similarProperties.isNotEmpty()) {
                Text("Similar Properties", style = MaterialTheme.typography.titleLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(similarProperties, key = { "sim_${it.id}" }) { sim ->
                        FeaturedSpotlightCard(
                            property = sim,
                            onClick = { onSelectSimilar(sim) },
                            onToggleFavorite = { onToggleFavorite(sim) }
                        )
                    }
                }
            }
        }
    }

    if (showBookingDialog) {
        BookVisitDialog(
            property = property,
            onDismiss = { showBookingDialog = false },
            onConfirmBooking = { date, slot, mode, message ->
                onBookVisit(date, slot, mode, message)
                showBookingDialog = false
            }
        )
    }

    if (showFullGalleryDialog) {
        AlertDialog(
            onDismissRequest = { showFullGalleryDialog = false },
            title = { Text("Photos", style = MaterialTheme.typography.headlineSmall) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(360.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    gallery.forEachIndexed { idx, (angle, resId) ->
                        Text("${idx + 1}. $angle", style = MaterialTheme.typography.titleMedium)
                        Image(
                            painter = painterResource(id = resId),
                            contentDescription = angle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFullGalleryDialog = false }) {
                    Text("Close", maxLines = 1, softWrap = false)
                }
            }
        )
    }
}

@Composable
private fun SpecColumn(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun BookVisitDialog(
    property: PropertyEntity,
    onDismiss: () -> Unit,
    onConfirmBooking: (String, String, String, String) -> Unit
) {
    val dateOptions = listOf(
        "10/12/2026 (Thu)",
        "12/12/2026 (Sat)",
        "13/12/2026 (Sun)",
        "15/12/2026 (Tue)"
    )
    val slotOptions = listOf(
        "10:00 AM - 11:30 AM",
        "12:00 PM - 01:30 PM",
        "04:00 PM - 05:30 PM",
        "06:00 PM - 07:30 PM"
    )
    val modeOptions = listOf(
        "In-Person Visit",
        "Video Call Tour"
    )

    var selectedDate by remember { mutableStateOf(dateOptions[1]) }
    var selectedSlot by remember { mutableStateOf(slotOptions[0]) }
    var selectedMode by remember { mutableStateOf(modeOptions[0]) }
    var optionalMessage by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Book a Visit", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = property.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text("Select Date", style = MaterialTheme.typography.titleSmall)
                dateOptions.forEach { d ->
                    FilterChip(
                        selected = selectedDate == d,
                        onClick = { selectedDate = d },
                        label = { Text(d, maxLines = 1, softWrap = false) }
                    )
                }

                Text("Select Time", style = MaterialTheme.typography.titleSmall)
                slotOptions.forEach { s ->
                    FilterChip(
                        selected = selectedSlot == s,
                        onClick = { selectedSlot = s },
                        label = { Text(s, maxLines = 1, softWrap = false) }
                    )
                }

                Text("Visit Mode", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    modeOptions.forEach { mode ->
                        FilterChip(
                            selected = selectedMode == mode,
                            onClick = { selectedMode = mode },
                            label = { Text(mode, maxLines = 1, softWrap = false) }
                        )
                    }
                }

                OutlinedTextField(
                    value = optionalMessage,
                    onValueChange = { optionalMessage = it },
                    label = { Text("Note (Optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirmBooking(selectedDate, selectedSlot, selectedMode, optionalMessage)
                },
                modifier = Modifier.testTag("confirm_visit_booking_button")
            ) {
                Text("Confirm", maxLines = 1, softWrap = false)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", maxLines = 1, softWrap = false)
            }
        }
    )
}

@Composable
fun CustomerFavoritesScreen(
    savedProperties: List<PropertyEntity>,
    onSelectProperty: (PropertyEntity) -> Unit,
    onToggleFavorite: (PropertyEntity) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "Saved (${savedProperties.size})",
                style = MaterialTheme.typography.headlineSmall
            )
        }

        if (savedProperties.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Saved Properties",
                    subtitle = "Tap the heart icon on any property to save it here."
                )
            }
        } else {
            items(savedProperties, key = { "fav_${it.id}" }) { property ->
                PropertyMarketplaceCard(
                    property = property,
                    onClick = { onSelectProperty(property) },
                    onToggleFavorite = { onToggleFavorite(property) }
                )
            }
        }
    }
}

@Composable
fun CustomerBookingsScreen(
    visits: List<SiteVisitEntity>,
    onCancelVisit: (SiteVisitEntity) -> Unit,
    onRescheduleVisit: (SiteVisitEntity, String, String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "My Visits (${visits.size})",
                style = MaterialTheme.typography.headlineSmall
            )
        }

        if (visits.isEmpty()) {
            item {
                EmptyMarketplaceState(
                    title = "No Visits Booked",
                    subtitle = "Open any property and tap BOOK A VISIT."
                )
            }
        } else {
            items(visits, key = { it.id }) { visit ->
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
                                text = visit.visitMode,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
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
                        if (visit.ownerResponseNote.isNotBlank()) {
                            Text(
                                text = visit.ownerResponseNote,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        if (visit.status == "Pending" || visit.status == "Confirmed") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        onRescheduleVisit(
                                            visit,
                                            "18/12/2026 (Fri)",
                                            "04:00 PM - 05:30 PM"
                                        )
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Change Time", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = { onCancelVisit(visit) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = MaterialTheme.colorScheme.error
                                    )
                                ) {
                                    Text("Cancel", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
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
fun EmptyMarketplaceState(title: String, subtitle: String) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Apartment,
                contentDescription = null,
                modifier = Modifier.size(44.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
