package com.slidenotes.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.StayCurrentLandscape
import androidx.compose.material.icons.filled.StayCurrentPortrait
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.slidenotes.app.model.PageOrientation
import com.slidenotes.app.model.PageTemplate

/**
 * Visual template selector for Blank, Narrow/Medium/Wide Lined, Narrow/Medium/Wide Grid, and Dotted pages.
 * Optionally includes a title TextField + Portrait/Landscape orientation picker when creating a new notebook.
 */
@Composable
fun PageTemplatePickerDialog(
    dialogTitle: String,
    askNoteTitle: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: (title: String, template: PageTemplate, orientation: PageOrientation) -> Unit
) {
    var noteTitle by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf(PageTemplate.LINED_MEDIUM) }
    var orientation by remember { mutableStateOf(PageOrientation.PORTRAIT) }

    val templates = remember { PageTemplate.entries.toList() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(dialogTitle, fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (askNoteTitle) {
                    OutlinedTextField(
                        value = noteTitle,
                        onValueChange = { noteTitle = it },
                        label = { Text("Not başlığı") },
                        placeholder = { Text("Örn: Fizik Ders Notu") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilterChip(
                            selected = orientation == PageOrientation.PORTRAIT,
                            onClick = { orientation = PageOrientation.PORTRAIT },
                            label = { Text("Dikey", fontSize = 12.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.StayCurrentPortrait, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = orientation == PageOrientation.LANDSCAPE,
                            onClick = { orientation = PageOrientation.LANDSCAPE },
                            label = { Text("Yatay", fontSize = 12.sp) },
                            leadingIcon = {
                                Icon(Icons.Default.StayCurrentLandscape, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 2 rows x 4 columns of crisp visual paper previews
                templates.chunked(4).forEach { rowItems ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        rowItems.forEach { tmpl ->
                            val isSelected = selected == tmpl
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) Color(0xFF2563EB) else Color(0xFFD1D5DB)
                                ),
                                color = if (isSelected) Color(0xFFEFF6FF) else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { selected = tmpl }
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.padding(6.dp)
                                ) {
                                    TemplatePreviewThumb(
                                        template = tmpl,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(52.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(Color.White)
                                    )
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = tmpl.displayName,
                                        fontSize = 9.5.sp,
                                        lineHeight = 11.sp,
                                        textAlign = TextAlign.Center,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 2
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val finalTitle = noteTitle.trim().ifBlank { "Yeni Not" }
                    onConfirm(finalTitle, selected, orientation)
                }
            ) {
                Text(if (askNoteTitle) "Oluştur" else "Ekle")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("İptal")
            }
        }
    )
}

@Composable
private fun TemplatePreviewThumb(
    template: PageTemplate,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val lineColor = Color(0xFFCBD5E1)
        val marginColor = Color(0xFFFCA5A5)
        val dotColor = Color(0xFF94A3B8)

        when (template) {
            PageTemplate.BLANK -> {}
            PageTemplate.LINED_NARROW, PageTemplate.LINED_MEDIUM, PageTemplate.LINED_WIDE -> {
                val step = when (template) {
                    PageTemplate.LINED_NARROW -> 5.dp.toPx()
                    PageTemplate.LINED_MEDIUM -> 8.dp.toPx()
                    else -> 12.dp.toPx()
                }
                var y = step
                while (y < size.height) {
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }
                val mx = size.width * 0.16f
                drawLine(marginColor, Offset(mx, 0f), Offset(mx, size.height), strokeWidth = 1.2f)
            }
            PageTemplate.GRID_NARROW, PageTemplate.GRID_MEDIUM, PageTemplate.GRID_WIDE -> {
                val step = when (template) {
                    PageTemplate.GRID_NARROW -> 5.dp.toPx()
                    PageTemplate.GRID_MEDIUM -> 8.dp.toPx()
                    else -> 12.dp.toPx()
                }
                var x = step
                while (x < size.width) {
                    drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                    x += step
                }
                var y = step
                while (y < size.height) {
                    drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                    y += step
                }
            }
            PageTemplate.DOTTED -> {
                val step = 7.dp.toPx()
                var y = step
                while (y < size.height) {
                    var x = step
                    while (x < size.width) {
                        drawCircle(dotColor, radius = 1.3f, center = Offset(x, y))
                        x += step
                    }
                    y += step
                }
            }
        }
    }
}
