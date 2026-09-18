// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseMnemonicGrid — 助记词 2 列 / N 列 网格(显示模式 + 输入模式)

package com.muse.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp

/**
 * 助记词显示网格(只读)。
 *
 * @param words 12 词
 * @param columns 列数(默认 2,匹配 Product X 设计图)
 * @param showIndex 是否显示序号(01/02/...)
 */
@Composable
fun MuseMnemonicGrid(
    words: List<String>,
    modifier: Modifier = Modifier,
    columns: Int = 2,
    showIndex: Boolean = true,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        words.chunked(columns).forEachIndexed { rowIdx, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { colIdx, word ->
                    val idx = rowIdx * columns + colIdx + 1
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (showIndex) {
                                Text(
                                    text = idx.toString().padStart(2, '0'),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.outline,
                                )
                            } else {
                                Box(Modifier)
                            }
                            Text(
                                text = word,
                                style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 助记词输入网格(12 个 OutlinedTextField)。
 *
 * @param words 当前输入值(List<String> 长度 12)
 * @param onWordChange 单格输入回调
 */
@Composable
fun MuseMnemonicInputGrid(
    words: List<String>,
    onWordChange: (index: Int, value: String) -> Unit,
    modifier: Modifier = Modifier,
    columns: Int = 2,
) {
    require(words.size == 12) { "MuseMnemonicInputGrid requires exactly 12 words" }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        words.chunked(columns).forEachIndexed { rowIdx, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEachIndexed { colIdx, word ->
                    val idx = rowIdx * columns + colIdx
                    OutlinedTextField(
                        value = word,
                        onValueChange = { onWordChange(idx, it.trim().lowercase()) },
                        placeholder = {
                            Text(
                                text = "${idx + 1}. 单词",
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                            )
                        },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .wrapContentSize(Alignment.CenterStart),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.None,
                            autoCorrectEnabled = false,
                            keyboardType = KeyboardType.Ascii,
                            imeAction = if (idx == 11) ImeAction.Done else ImeAction.Next,
                        ),
                    )
                }
            }
        }
    }
}
