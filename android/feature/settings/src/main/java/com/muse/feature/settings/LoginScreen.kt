// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoginScreen — Product X 1:1 第二轮优化 (Screen #3 注册/登录)
//
// 流程不变:
//   - 默认 Login;顶部 pill Tab 切换 Register/Login
//   - 成功 → 触发 navigate 到 MnemonicBackupScreen(强制备份 12 词)
//
// 设计优化(2026-09-12 第三轮):
//   - 顶部品牌区:渐变圆形 Logo + tagline + 版本标签
//   - 双 pill Tab:active 紫青渐变填充 + 紫色阴影,不再是纯紫块
//   - 输入框:rounded 16dp 圆角 + icon prefix(邮箱/锁)+ 聚焦时紫色 outline 加粗
//   - 密码强度条:active 段改为渐变填充 + 文字颜色跟随强度色
//   - 底部 "OR" divider + 第三方登录图标占位
//   - 卡片用 surfaceContainer + 大圆角 24dp + tonalElevation,不再是扁矩形

package com.muse.feature.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Email
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import com.muse.crypto.AuthSessionStore
import com.muse.crypto.LoginResponse
import com.muse.crypto.LoginService
import com.muse.designsystem.MusePasswordMeter
import com.muse.designsystem.MusePrimaryButton
import com.muse.designsystem.MuseSecondaryButton
import com.muse.designsystem.PasswordStrength
import com.muse.designsystem.calculatePasswordStrength
import com.muse.designsystem.neonGlow
import com.muse.feature.sync.api.AuthSession
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LoginViewModel @Inject constructor(
    val loginService: LoginService,
    private val authSessionStore: AuthSessionStore,
    private val authSession: AuthSession,
) : androidx.lifecycle.ViewModel() {

    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var confirmPassword by mutableStateOf("")
    var isRegisterMode by mutableStateOf(false)
    var errorMessage by mutableStateOf<String?>(null)
    var isLoading by mutableStateOf(false)
    var onSuccess: ((LoginResponse) -> Unit)? = null

    fun submit() {
        if (email.isBlank() || password.isBlank()) {
            errorMessage = "Email + password required"
            return
        }
        if (password.length < 8) {
            errorMessage = "Password must be at least 8 chars"
            return
        }
        if (!password.any { it.isDigit() }) {
            errorMessage = "Password must contain at least one digit"
            return
        }
        isLoading = true
        errorMessage = null
        viewModelScope.launch {
            val pwd = password.toCharArray()
            val resp = if (isRegisterMode) {
                loginService.register(email, pwd)
            } else {
                loginService.login(email, pwd)
            }
            isLoading = false
            resp.fold(
                onSuccess = { resp ->
                    authSessionStore.setLastResponse(resp)
                    authSession.update(
                        AuthSession.State(
                            accessToken = resp.access_token,
                            refreshToken = resp.refresh_token,
                            userId = resp.user_id,
                            deviceId = resp.device_id,
                        ),
                    )
                    onSuccess?.invoke(resp)
                },
                onFailure = { errorMessage = it.message ?: "login failed" },
            )
        }
    }

    fun signOut() {
        authSessionStore.clear()
        authSession.update(AuthSession.State())
    }
}

@Composable
fun LoginScreen(
    viewModel: LoginViewModel,
    onNavigateToMnemonic: (LoginResponse) -> Unit,
) {
    androidx.compose.runtime.LaunchedEffect(viewModel) {
        viewModel.onSuccess = { resp ->
            onNavigateToMnemonic(resp)
        }
    }

    var agreedTerms by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var emailFocused by remember { mutableStateOf(false) }
    var passwordFocused by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState()),
    ) {
        Spacer(Modifier.height(40.dp))

        // ──── 顶部品牌区 ────
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 灵犀 logo(80dp)— 用真实品牌 PNG 替代 SmartToy placeholder
            // (灵犀 logo = 人形 + 第三只眼 + 神经连接,品牌色紫青渐变)
            Box(
                modifier = Modifier
                    .size(80.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            listOf(
                                MaterialTheme.colorScheme.primary,
                                MaterialTheme.colorScheme.tertiary,
                                MaterialTheme.colorScheme.secondary,
                            ),
                        ),
                    )
                    .neonGlow(
                        color = MaterialTheme.colorScheme.primary,
                        cornerRadius = 40.dp,
                        blurRadius = 16.dp,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(com.muse.designsystem.R.drawable.ic_muse_logo_foreground),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.size(60.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "欢迎回来",
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontSize = 24.sp,
                    letterSpacing = 0.3.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (viewModel.isRegisterMode) "创建账户,开启你的本地 AI 陪伴" else "登录账户,继续你的对话",
                style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.2.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(28.dp))

        // ──── 卡片容器:双 Tab + 表单 ────
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
            ) {
                // pill 双 Tab(active 用渐变填充 + 紫色阴影)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(4.dp),
                ) {
                    PillTab(
                        text = "注册新账户",
                        icon = Icons.Outlined.PersonAdd,
                        selected = viewModel.isRegisterMode,
                        onClick = { viewModel.isRegisterMode = true },
                        modifier = Modifier.weight(1f),
                    )
                    PillTab(
                        text = "已有账户登录",
                        selected = !viewModel.isRegisterMode,
                        onClick = { viewModel.isRegisterMode = false },
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(Modifier.height(20.dp))

                // 邮箱输入框(带 icon prefix + 聚焦态 outline 加粗)
                OutlinedTextField(
                    value = viewModel.email,
                    onValueChange = { viewModel.email = it.trim() },
                    label = { Text("邮箱", style = MaterialTheme.typography.labelMedium) },
                    placeholder = { Text("user@example.com", style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Email,
                            contentDescription = null,
                            tint = if (emailFocused) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(12.dp))

                // 密码输入框
                OutlinedTextField(
                    value = viewModel.password,
                    onValueChange = { viewModel.password = it },
                    label = { Text("设置主密码", style = MaterialTheme.typography.labelMedium) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = null,
                            tint = if (passwordFocused) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                imageVector = if (showPassword) Icons.Outlined.VisibilityOff
                                else Icons.Outlined.Visibility,
                                contentDescription = if (showPassword) "隐藏密码" else "显示密码",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    },
                    visualTransformation = if (showPassword) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                MusePasswordMeter(strength = calculatePasswordStrength(viewModel.password))

                // 确认密码(注册模式)
                if (viewModel.isRegisterMode) {
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = viewModel.confirmPassword,
                        onValueChange = { viewModel.confirmPassword = it },
                        label = { Text("确认密码", style = MaterialTheme.typography.labelMedium) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.Lock,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Spacer(Modifier.height(16.dp))

                // 协议勾选
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = agreedTerms,
                        onCheckedChange = { agreedTerms = it },
                    )
                    Text(
                        text = "我已阅读并同意 ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "《服务协议》",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { },
                    )
                    Text(
                        text = " 与 ",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "《隐私政策》",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { },
                    )
                }

                if (viewModel.errorMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = viewModel.errorMessage!!,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }

                Spacer(Modifier.height(16.dp))

                MusePrimaryButton(
                    text = if (viewModel.isRegisterMode) "创建账户并备份助记词"
                    else "登录",
                    onClick = { viewModel.submit() },
                    enabled = !viewModel.isLoading && (viewModel.isRegisterMode.not() || agreedTerms),
                )

                if (viewModel.isRegisterMode) {
                    Spacer(Modifier.height(8.dp))
                    MuseSecondaryButton(
                        text = "已有账户,直接登录",
                        onClick = { viewModel.isRegisterMode = false },
                        fullWidth = true,
                    )
                }
            }
        }

        Spacer(Modifier.height(28.dp))

        // ──── "OR" divider ────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                thickness = 1.dp,
            )
            Text(
                text = "  稍后  ",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 1.sp),
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            HorizontalDivider(
                modifier = Modifier.weight(1f),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                thickness = 1.dp,
            )
        }

        Spacer(Modifier.height(20.dp))

        // 底部 3 个圆形 icon 占位(社交登录)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SocialIconChip(letter = "微", label = "微信")
            SocialIconChip(letter = "G", label = "Google")
            SocialIconChip(letter = "A", label = "Apple")
        }

        Spacer(Modifier.height(40.dp))

        // 底部隐私加密角标
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondary),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "本地优先 · 数据不出设备",
                style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.3.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(40.dp))
    }
}

/**
 * pill 样式 Tab — active 用紫青渐变填充 + 紫色 neon glow
 */
@Composable
private fun PillTab(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val gradient = Brush.horizontalGradient(
        listOf(
            MaterialTheme.colorScheme.primary,
            MaterialTheme.colorScheme.tertiary,
        ),
    )
    val mod = modifier
        .clip(RoundedCornerShape(50))
        .let {
            if (selected) {
                it.background(gradient)
                    .neonGlow(
                        color = MaterialTheme.colorScheme.primary,
                        cornerRadius = 50.dp,
                        blurRadius = 12.dp,
                        spreadRadius = 1.dp,
                    )
            } else {
                it.background(MaterialTheme.colorScheme.surfaceContainerHigh)
            }
        }
        .clickable(onClick = onClick)
        .padding(vertical = 10.dp)

    Row(
        modifier = mod,
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                letterSpacing = 0.3.sp,
            ),
            color = if (selected) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
        )
    }
}

/**
 * 社交登录圆形 chip 占位
 */
@Composable
private fun SocialIconChip(letter: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable { },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = letter,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
