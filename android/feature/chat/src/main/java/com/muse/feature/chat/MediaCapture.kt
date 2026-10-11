// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MediaCapture — 采集层的文件/URI/录音工具
//
// 只负责"把媒体弄到手并给出可持久读取的 URI",不含任何推理逻辑。
// 推理接入(图片 mmproj / 音频 ASR)是下一步的事,这里先把入口打通。
//
// 三个坑在实现里已处理:
//   1. 拍照产物在 cacheDir,跨进程交给系统相机必须走 FileProvider,
//      直接传 file:// 在 target ≥ 24 会抛 FileUriExposedException。
//   2. 录音必须落成 PCM WAV,不能用 MediaRecorder 的 AAC/MPEG_4。
//      实测(2026-10-10):MediaRecorder 出的 m4a 喂给 llama.cpp 直接报
//      "failed to decode buffer as either image or audio" —— mtmd 音频路径
//      不解 AAC。TTS 出的 24kHz PCM WAV 同链路则完全正常。
//      所以改用 AudioRecord 抓裸 PCM,自己补 44 字节 WAV 头。
//   3. 采样率固定 16kHz 单声道:既是 whisper/ASR 的通用输入格式,
//      也让编码体积最小(1 秒 ≈ 32KB)。

package com.muse.feature.chat

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 采集层对外暴露的附件类型 */
enum class AttachmentKind { IMAGE, VOICE }

data class PendingAttachment(
    val kind: AttachmentKind,
    val uri: Uri,
    val mimeType: String,
    /** 音频时长(ms);图片为 0 */
    val durationMs: Long = 0L,
    /** 展示用短标签,如 "3.2 秒" / "照片" */
    val label: String = "",
)

object MediaCapture {

    const val IMAGE_MIME = "image/jpeg"

    private const val SAMPLE_RATE = 16_000
    private val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
    private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    const val VOICE_MIME = "audio/wav"

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    // ---------- 文件落盘 ----------

    private fun cacheFile(context: Context, dir: String, name: String): File =
        File(File(context.cacheDir, dir).apply { mkdirs() }, name)

    /** 拍照:建好空文件并返回 FileProvider Uri,交给 TakePicture 写入 */
    fun newCaptureUri(context: Context): Pair<Uri, File> {
        val f = cacheFile(context, "captures", "IMG-${stamp()}.jpg")
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            f,
        )
        return uri to f
    }

    /** 录音:建好目标文件(.wav,不是 m4a —— 见类注释第 2 条) */
    fun newVoiceFile(context: Context): File =
        cacheFile(context, "voice", "VOICE-${stamp()}.wav")

    // ---------- 录音 ----------

    /**
     * 录音会话:AudioRecord 抓裸 PCM → 停止时补 WAV 头。
     *
     * 用 AudioRecord 而非 MediaRecorder,是因为 llama.cpp 的 mtmd 音频路径
     * 不解 AAC(实测 m4a 直接报 "failed to decode buffer as either image or audio")。
     */
    class VoiceRecorder internal constructor(
        private val target: File,
        private val pcmFile: File,
        private val record: AudioRecord,
        private val thread: Thread,
        private val running: java.util.concurrent.atomic.AtomicBoolean,
    ) {
        fun stop(): File? {
            running.set(false)
            runCatching { thread.join(1500) }
            runCatching { record.stop() }
            runCatching { record.release() }
            val pcmLen = pcmFile.length()
            if (pcmLen <= 0) {
                pcmFile.delete(); target.delete(); return null
            }
            target.outputStream().use { out ->
                out.write(wavHeader(pcmLen.toInt()))
                pcmFile.inputStream().use { it.copyTo(out) }
            }
            pcmFile.delete()
            return target.takeIf { it.length() > WAV_HEADER_BYTES }
        }

        fun cancel() {
            running.set(false)
            runCatching { thread.join(800) }
            runCatching { record.stop() }
            runCatching { record.release() }
            pcmFile.delete()
            target.delete()
        }
    }

    /**
     * 开始录音。调用方必须已持有 RECORD_AUDIO 权限,否则构造 AudioRecord 会抛。
     */
    fun startRecording(context: Context, target: File): VoiceRecorder {
        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        require(minBuf > 0) { "AudioRecord 不支持 16kHz/单声道/PCM16" }
        val rec = AudioRecord(
            android.media.MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            maxOf(minBuf * 2, SAMPLE_RATE / 4),   // 1/4 秒缓冲,够用且不占内存
        )
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord 初始化失败" }

        val pcm = cacheFile(context, "voice", "tmp-${stamp()}.pcm")
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val t = Thread {
            val buf = ByteArray(minBuf)
            pcm.outputStream().use { out ->
                while (running.get()) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) out.write(buf, 0, n)
                }
            }
        }
        rec.startRecording()
        t.start()
        return VoiceRecorder(target, pcm, rec, t, running)
    }

    /** 标准 44 字节 WAV 头(PCM / 单声道 / 16-bit) */
    private const val WAV_HEADER_BYTES = 44

    private fun wavHeader(pcmBytes: Int): ByteArray {
        val byteRate = SAMPLE_RATE * 2   // 单声道 × 16bit
        return java.io.ByteArrayOutputStream(44).apply {
            write("RIFF".toByteArray(Charsets.US_ASCII))
            writeIntLE(pcmBytes + 36)
            write("WAVE".toByteArray(Charsets.US_ASCII))
            write("fmt ".toByteArray(Charsets.US_ASCII))
            writeIntLE(16)                 // fmt chunk size
            writeShortLE(1)                // PCM
            writeShortLE(1)                // 单声道
            writeIntLE(SAMPLE_RATE)
            writeIntLE(byteRate)
            writeShortLE(2)                // block align
            writeShortLE(16)               // bits per sample
            write("data".toByteArray(Charsets.US_ASCII))
            writeIntLE(pcmBytes)
        }.toByteArray()
    }

    private fun java.io.ByteArrayOutputStream.writeIntLE(v: Int) {
        write(v and 0xFF); write(v shr 8 and 0xFF); write(v shr 16 and 0xFF); write(v shr 24 and 0xFF)
    }

    private fun java.io.ByteArrayOutputStream.writeShortLE(v: Int) {
        write(v and 0xFF); write(v shr 8 and 0xFF)
    }

    // ---------- 展示与时长 ----------

    fun formatDuration(ms: Long): String = String.format("%.1f 秒", ms / 1000.0)

    /**
     * 从文件读真实时长。
     *
     * 比墙钟计时可靠:录制过程中 Activity 可能被回收/重建,recordingSince 会丢,
     * 而文件里的时长始终是对的。取不到时回退到传入值。
     */
    fun probeDurationMs(file: File, fallbackMs: Long = 0L): Long = try {
        android.media.MediaMetadataRetriever().use { r ->
            r.setDataSource(file.absolutePath)
            r.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?: fallbackMs
        }
    } catch (e: Exception) {
        fallbackMs
    }

    /** 文件字节数转人类可读,用于音频气泡 */
    fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "%.1f MB".format(bytes / 1024.0 / 1024.0)
    }
}