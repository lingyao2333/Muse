// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// ChatScreen — Product X 第四轮优化 (Screen #6 对话主屏)
//
// 业务逻辑保持 ChatViewModel 不变;UI 优化:
//   - TopBar:大圆角圆形 persona avatar(紫青渐变填充)+ 加密锁图标 + 在线点
//   - 消息流:日期分隔 chip + 用户右 / AI 左气泡(已 MuseChatBubble)
//   - 输入栏:rounded 输入框 + model chip "Qwen3.8-27B" + 附件 icon + emoji icon + 紫青渐变 send
//   - Drawer:左侧滑入,头部渐变 + 完整会话历史 + 设置入口
//   - M3.5 锁定卡:MuseLockedCard 红 banner

package com.muse.feature.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.People
import androidx.compose.material.icons.outlined.Send
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.hilt.navigation.compose.hiltViewModel
import com.muse.designsystem.LockMode
import com.muse.designsystem.MuseChatBubble
import com.muse.designsystem.MuseLockedCard
import com.muse.memory.crypto.PassphraseKeyWrapper
import com.muse.protocol.Message
import com.muse.protocol.MessageRole
import kotlinx.coroutines.launch
import java.io.File
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onOpenPersonaSwitch: () -> Unit = {},
    onOpenAuth: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel(),
) {
    val personaState by viewModel.personaState.collectAsState()
    val sessions by viewModel.sessions.collectAsState()
    val messages by viewModel.messages.collectAsState()
    val input by viewModel.input.collectAsState()
    val isGenerating by viewModel.isGenerating.collectAsState()
    val currentSessionId by viewModel.currentSessionId.collectAsState()
    val modelChip by viewModel.modelChip.collectAsState()
    val localTierBanner by viewModel.localTierBanner.collectAsState()
    val streamingText by viewModel.streamingText.collectAsState()
    // Sprint 52:待删除会话(非 null 时显示确认弹窗)
    var pendingDeleteSession by remember { mutableStateOf<com.muse.protocol.Session?>(null) }
    val error by viewModel.error.collectAsState()
    val lastResponse by viewModel.lastResponse.collectAsState()
    val isLocked by viewModel.isLocked.collectAsState()
    val cryptoMode by viewModel.cryptoMode.collectAsState()
    val pendingAttachment by viewModel.pendingAttachment.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current

    // ══════════ 采集层(2026-10-10)══════════
    // 拍照:URI 必须先建好再 launch —— TakePicture 只负责"让系统相机写进这个 URI",
    // 事后无法再指定落点。
    var pendingCameraUri by remember { mutableStateOf<android.net.Uri?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }
    var showAttachmentSheet by remember { mutableStateOf(false) }

    // 录音:MediaRecorder 跨重组存活;recordingSince 只用于显示时长
    var recorder by remember { mutableStateOf<MediaCapture.VoiceRecorder?>(null) }
    var recordingFile by remember { mutableStateOf<File?>(null) }
    var recordingSince by remember { mutableStateOf(0L) }

    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { ok ->
        val uri = pendingCameraUri
        if (ok && uri != null) {
            viewModel.attach(AttachmentKind.IMAGE, uri, MediaCapture.IMAGE_MIME)
        } else {
            // 用户取消 → 清掉半截文件,别留在 cacheDir
            pendingCameraFile?.delete()
            viewModel.clearAttachment()
        }
        pendingCameraUri = null
        pendingCameraFile = null
    }

    // 相册:Photo Picker(Android 13+)走系统选择器,无需存储权限
    val pickImageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) viewModel.attach(AttachmentKind.IMAGE, uri, MediaCapture.IMAGE_MIME)
    }

    val requestCameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val (uri, file) = MediaCapture.newCaptureUri(context)
            pendingCameraUri = uri
            pendingCameraFile = file
            takePictureLauncher.launch(uri)
        }
    }

    val requestMicPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            val f = MediaCapture.newVoiceFile(context)
            recordingFile = f
            recordingSince = System.currentTimeMillis()
            recorder = MediaCapture.startRecording(context, f)
        }
    }

    // 页面销毁必须释放:否则 MediaRecorder 持有麦克风,系统录音/电话都打不进来
    DisposableEffect(Unit) {
        onDispose {
            recorder?.let { r -> r.cancel() }
            recorder = null
        }
    }

    fun startRecording() {
        requestMicPermission.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    fun stopRecording() {
        val rec = recorder ?: return
        val wallClockMs = if (recordingSince > 0) System.currentTimeMillis() - recordingSince else 0L
        var durationMs = wallClockMs
        recorder = null
        recordingSince = 0
        recordingFile = null
        run {
            val out = rec.stop()
            if (out != null) {
                // 时长以文件为准,墙钟只作兜底 —— 4.4s 的录音曾被显示成 0.4s
                durationMs = MediaCapture.probeDurationMs(out, durationMs)
                viewModel.attach(
                    kind = AttachmentKind.VOICE,
                    uri = androidx.core.content.FileProvider.getUriForFile(
                        context, "${context.packageName}.fileprovider", out,
                    ),
                    mimeType = MediaCapture.VOICE_MIME,
                    durationMs = durationMs,
                )
            }
        }
    }

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val drawerState = androidx.compose.material3.rememberDrawerState(DrawerValue.Closed)

    val activePersona = (personaState as? com.muse.persona.PersonaState.Active)?.persona
    val personaName = activePersona?.name ?: "Muse"
    val personaLetter = personaName.firstOrNull()?.toString() ?: "?"

    LaunchedEffect(sessions) {
        if (currentSessionId == null && sessions.isNotEmpty()) {
            viewModel.switchSession(sessions.first().id)
        }
    }

    LaunchedEffect(messages) {
        // Sprint 58.1:滚动目标 = LazyColumn 里最后一条消息的 item 序号。
        // index 0 是"今天"日期头,消息项整体 +1 —— 旧代码 messages.size - 1
        // 恰好停在倒数第二条,最新一问一答永远在屏幕外(e2e 实测踩中)。
        // 以 messages 列表本身为 key:每次 DB 发射(追加/切换会话)都滚到底。
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size)
    }

    LaunchedEffect(streamingText) {
        // Sprint 59:流式期间跟随滚动(instant,避免逐 chunk 动画卡顿)
        if (streamingText != null && isGenerating) {
            listState.scrollToItem(messages.size + 1)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet {
                Column(modifier = Modifier.padding(20.dp)) {
                    // 头部品牌区(渐变)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.tertiary,
                                        ),
                                    ),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Product X",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(Modifier.height(20.dp))

                    // 新建对话(渐变 pill)
                    Surface(
                        onClick = { viewModel.createNewSession() },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 12.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "新建对话",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                    Spacer(Modifier.height(16.dp))

                    // 会话历史
                    Text(
                        text = "最近会话",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    sessions.forEach { session ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            NavigationDrawerItem(
                                label = { Text(session.title) },
                                selected = session.id == currentSessionId,
                                onClick = { viewModel.switchSession(session.id) },
                                modifier = Modifier.weight(1f),
                            )
                            IconButton(
                                onClick = { pendingDeleteSession = session },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(
                                    Icons.Outlined.Delete,
                                    contentDescription = "删除会话",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))

                    // 底部设置入口(Sprint 41+:接到 settings 路由,不再误跳 Login)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onOpenSettings() }
                            .padding(vertical = 12.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Outlined.Settings,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "设置",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        gesturesEnabled = true,
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // 渐变圆形 persona avatar
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                MaterialTheme.colorScheme.primary,
                                                MaterialTheme.colorScheme.tertiary,
                                            ),
                                        ),
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = personaLetter,
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = personaName,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    // 在线点(青色)
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.secondary),
                                    )
                                }
                                Text(
                                    text = "本地推理 · 端到端加密",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Outlined.Menu, contentDescription = "会话列表")
                        }
                    },
                    actions = {
                        // 加密锁指示器
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                            modifier = Modifier.size(32.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Outlined.Lock,
                                    contentDescription = "加密",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                        IconButton(onClick = onOpenPersonaSwitch) {
                            Icon(Icons.Outlined.People, contentDescription = "切换 Persona")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
            },
            bottomBar = {
                Column {
                    if (isLocked) {
                        MuseLockedCard(
                            mode = when (cryptoMode) {
                                PassphraseKeyWrapper.Mode.BIO -> LockMode.BIO
                                PassphraseKeyWrapper.Mode.NOBIO -> LockMode.NOBIO
                            },
                            onUnlock = {
                                scope.launch {
                                    if (cryptoMode == PassphraseKeyWrapper.Mode.BIO) {
                                        val activity = context as? FragmentActivity
                                        if (activity != null) {
                                            val verified = viewModel.biometricGateProvider.prompt(
                                                activity = activity,
                                                title = "解锁 Muse",
                                                subtitle = "验证以恢复访问加密数据",
                                            )
                                            if (verified) viewModel.unlock()
                                        }
                                    } else {
                                        viewModel.unlock()
                                    }
                                }
                            },
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        )
                    }
                    // 输入栏
                    ChatInputBar(
                        input = input,
                        personaName = personaName,
                        modelChip = modelChip,
                        onInputChange = viewModel::onInputChange,
                        isGenerating = isGenerating,
                        isLocked = isLocked,
                        onSend = viewModel::sendMessage,
                        // ── 采集层 ──
                        pendingAttachment = pendingAttachment,
                        isRecording = recorder != null,
                        onOpenAttachmentSheet = { showAttachmentSheet = true },
                        onPickCamera = {
                            requestCameraPermission.launch(android.Manifest.permission.CAMERA)
                        },
                        onPickGallery = {
                            pickImageLauncher.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                            )
                        },
                        onToggleRecord = { if (recorder == null) startRecording() else stopRecording() },
                        onRemoveAttachment = viewModel::clearAttachment,
                    )
                }
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { padding ->
            Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            // Sprint 58:本地档不可用横幅(引导去设置,避免静默 echo mock 误导用户)
            when (localTierBanner) {
                ChatViewModel.LocalTierBanner.NEEDS_SETUP -> ModelMissingBanner(
                    text = "未检测到可用本地模型,消息将由占位服务回答。" +
                        "请到 设置 → AI 模型 导入/下载 GGUF,或启用云端直连。",
                    onOpenSettings = onOpenSettings,
                )
                ChatViewModel.LocalTierBanner.CLOUD_COVERING -> ModelMissingBanner(
                    text = "本地模型未就绪;云端直连已启用,消息将由云端主力承接。",
                    onOpenSettings = onOpenSettings,
                    actionLabel = "查看设置",
                )
                ChatViewModel.LocalTierBanner.NONE -> {}
            }
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 顶部日期分隔
                item {
                    Box(
                        modifier = Modifier.fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Text(
                                text = "今天",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
                items(messages, key = { it.id }) { msg ->
                    MuseChatBubble(
                        text = msg.content,
                        isUser = msg.role == MessageRole.USER,
                        source = messageBadge(msg),
                        // Sprint 61:附件落盘路径,非空则渲染真实缩略图取代 "[图片]" 占位
                        attachmentPath = msg.attachmentUri,
                    )
                }
                // Sprint 59 C4:流式生成气泡(增量渲染;完成后并入消息列表)
                if (streamingText != null && isGenerating) {
                    item(key = "streaming") {
                        MuseChatBubble(text = streamingText!!, isUser = false, source = null)
                    }
                }
            }
            }
        }
    }

    error?.let { msg ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            title = { Text("错误") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text("好") } },
        )
    }

    pendingDeleteSession?.let { session ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSession = null },
            title = { Text("删除会话") },
            text = {
                Text("「${session.title}」及其全部消息将被永久删除,此操作不可恢复。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteSession(session.id)
                        pendingDeleteSession = null
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSession = null }) { Text("取消") }
            },
        )
    }

    // 采集入口:附件按钮点开。放在 Scaffold 外层,避免被 bottomBar 的 Column 裁切
    if (showAttachmentSheet) {
        ModalBottomSheet(
            onDismissRequest = { showAttachmentSheet = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            AttachmentSheet(
                onPickCamera = {
                    showAttachmentSheet = false
                    requestCameraPermission.launch(android.Manifest.permission.CAMERA)
                },
                onPickGallery = {
                    showAttachmentSheet = false
                    pickImageLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onRecordVoice = {
                    showAttachmentSheet = false
                    startRecording()
                },
            )
        }
    }
}

@Composable
private fun ChatInputBar(
    input: String,
    personaName: String,
    modelChip: String,
    onInputChange: (String) -> Unit,
    isGenerating: Boolean,
    isLocked: Boolean,
    onSend: () -> Unit,
    // ── 采集层 ──
    pendingAttachment: PendingAttachment? = null,
    isRecording: Boolean = false,
    onOpenAttachmentSheet: () -> Unit = {},
    onPickCamera: () -> Unit = {},
    onPickGallery: () -> Unit = {},
    onToggleRecord: () -> Unit = {},
    onRemoveAttachment: () -> Unit = {},
) {
    var showEmojiPanel by remember { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            // 顶部 model chip + 计数
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.secondary),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "$modelChip · 本地",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
                Text(
                    text = "${input.length} / 4096",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(8.dp))

            // 待发附件预览(采集层):发送前让用户看清挂了什么,可一键摘掉
            if (pendingAttachment != null) {
                PendingAttachmentChip(
                    attachment = pendingAttachment,
                    onRemove = onRemoveAttachment,
                )
                Spacer(Modifier.height(6.dp))
            }

            // 2026-12-24:本地表情面板(点击追加到输入框,再点 emoji 按钮收起)
            if (showEmojiPanel) {
                val emojis = listOf("😀", "😂", "😊", "👍", "❤️", "🙏", "🎉", "🤔")
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    emojis.forEach { emoji ->
                        TextButton(
                            onClick = { onInputChange(input + emoji) },
                            enabled = !isGenerating && !isLocked,
                        ) { Text(emoji, style = MaterialTheme.typography.titleMedium) }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }

            // 输入行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onOpenAttachmentSheet,
                    enabled = !isGenerating && !isLocked,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AttachFile,
                        contentDescription = "附件",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = input,
                    onValueChange = onInputChange,
                    placeholder = {
                        Text(
                            if (isLocked) "🔒 已锁定 — 点上方解锁"
                            else "与 $personaName 聊聊...",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 4,
                    enabled = !isGenerating && !isLocked,
                    shape = RoundedCornerShape(50),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                    ),
                )
                IconButton(
                    onClick = onToggleRecord,
                    enabled = !isGenerating && !isLocked,
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                        contentDescription = if (isRecording) "停止录音" else "语音消息",
                        tint = if (isRecording) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                IconButton(
                    onClick = { showEmojiPanel = !showEmojiPanel },
                    enabled = !isGenerating && !isLocked,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AddReaction,
                        contentDescription = "表情",
                        tint = if (showEmojiPanel) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primary,
                                    MaterialTheme.colorScheme.tertiary,
                                ),
                            ),
                        )
                        // 附件也算内容:用户可能只发一张图/一段语音而不打字
                    .clickable(
                        enabled = (input.isNotBlank() || pendingAttachment != null) &&
                            !isGenerating && !isLocked,
                    ) {
                            android.util.Log.i("ChatScreen", "发送按钮被点击")
                            onSend()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isGenerating) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(
                            Icons.Outlined.Send,
                            contentDescription = "发送",
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}

// ── 采集层 UI(2026-10-10)────────────────────────────────────────

/**
 * 附件来源选择弹层。
 *
 * 相册走 Photo Picker(免权限),拍照需 CAMERA,录音需 RECORD_AUDIO——
 * 权限在点击时才申请,不进页面就弹窗。
 */
@Composable
private fun AttachmentSheet(
    onPickCamera: () -> Unit,
    onPickGallery: () -> Unit,
    onRecordVoice: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = "添加附件",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 24.dp, bottom = 8.dp),
        )
        AttachmentSheetItem(Icons.Outlined.CameraAlt, "拍照", onPickCamera)
        AttachmentSheetItem(Icons.Outlined.PhotoLibrary, "相册", onPickGallery)
        AttachmentSheetItem(Icons.Outlined.Mic, "语音消息", onRecordVoice)
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AttachmentSheetItem(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 24.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(20.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 待发附件的预览条 */
@Composable
private fun PendingAttachmentChip(
    attachment: PendingAttachment,
    onRemove: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = when (attachment.kind) {
                    AttachmentKind.IMAGE -> Icons.Outlined.Image
                    AttachmentKind.VOICE -> Icons.Outlined.Mic
                },
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = when (attachment.kind) {
                    AttachmentKind.IMAGE -> "已选择图片"
                    AttachmentKind.VOICE -> "已录制语音 ${attachment.label}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onRemove) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "移除附件",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

// ── Sprint 58:本地档不可用横幅 + 消息角标 ──────────────────────────

/**
 * 本地档不可用时置顶横幅:
 * - NEEDS_SETUP:本地缺失 + 云端未启用,消息会落 echo 占位,必须引导配置
 * - CLOUD_COVERING:本地缺位但云端直连已启用,提示 informational
 */
@Composable
private fun ModelMissingBanner(
    text: String,
    onOpenSettings: () -> Unit,
    actionLabel: String = "去设置",
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onOpenSettings) { Text(actionLabel) }
        }
    }
}

/**
 * 气泡角标:路由路径 + 实际命中档("FAST_PATH · 本地")。
 * 历史消息无 source(旧列 NULL)时只显示 path,行为与 Sprint 58 之前一致。
 */
private fun messageBadge(msg: Message): String? {
    val path = msg.inferencePath?.takeIf { it.isNotBlank() }
    val src = when (msg.source) {
        "local" -> "本地"
        "cache" -> "缓存"
        "remote-hongyuan" -> "云端直连"
        null, "" -> null
        else -> msg.source
    }
    return listOfNotNull(path, src).joinToString(" · ").takeIf { it.isNotBlank() }
}
