// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ConsentDialog — 好友档案上传前双重同意弹窗(法规 R15 强制)
//
// 法规依据:
// - 《互联网信息服务深度合成管理规定》第十四条:人脸生成/编辑须单独同意
// - 《民法典》肖像权:使用他人肖像须取得本人明确同意
// - 《人工智能生成合成内容标识办法》R5:生成内容必须标识
//
// 同意项(4 项必勾,缺一不可):
// 1. 已获得此人明确同意
// 2. 此人非未成年人
// 3. 照片将发送到用户选定的 AI Provider(豆包/文心/OpenAI)分析
// 4. 已知 Muse 仅本地保存档案,原图不存,只存缩略图
//
// 不允许:跳过任何一项就关闭弹窗(法规要求)

package com.muse.feature.contact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/**
 * 好友档案上传前双重同意弹窗
 *
 * @param aiProviderName 当前选定的 AI Provider("豆包"/"文心"/"OpenAI"/"手动")
 * @param onConfirm 用户勾选全部 4 项后点"同意并继续"
 * @param onDismiss 用户点"取消"或 X
 */
@Composable
fun ConsentDialog(
    aiProviderName: String,
    onConfirm: (timestampMs: Long) -> Unit,
    onDismiss: () -> Unit,
) {
    var check1 by remember { mutableStateOf(false) }  // 已获同意
    var check2 by remember { mutableStateOf(false) }  // 非未成年
    var check3 by remember { mutableStateOf(false) }  // 知会发送 AI
    var check4 by remember { mutableStateOf(false) }  // 知会本地保存

    val allChecked = check1 && check2 && check3 && check4

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📸 上传好友照片前请确认") },
        text = {
            Column {
                Text(
                    "您即将创建一张好友档案。根据中国法规《互联网信息服务深度合成管理规定》《民法典》,需要您逐项确认:",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(12.dp))

                ConsentCheckItem(
                    checked = check1,
                    onChange = { check1 = it },
                    text = "☑ 我已获得此人明确同意(法规 R15)",
                )
                ConsentCheckItem(
                    checked = check2,
                    onChange = { check2 = it },
                    text = "☑ 此人不是未成年人(法规 R3)",
                )
                ConsentCheckItem(
                    checked = check3,
                    onChange = { check3 = it },
                    text = "☑ 照片将发送到 [$aiProviderName] 进行人脸分析",
                )
                ConsentCheckItem(
                    checked = check4,
                    onChange = { check4 = it },
                    text = "☑ 已知 Muse 仅本地保存档案,原图不存,只存缩略图(法规 R15)",
                )

                Spacer(Modifier.height(8.dp))
                Text(
                    "⚠️ 缺一项无法继续;取消则不创建档案。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(System.currentTimeMillis()) },
                enabled = allChecked,
            ) {
                Text("同意并继续")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

@Composable
private fun ConsentCheckItem(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    text: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onChange,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
