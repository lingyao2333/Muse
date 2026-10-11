// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// MuseLocalProviderBatteryInstrumentedTest — 在**真实生产入口**跑端侧质量题库
//
// 为什么放在 :core:local 而不是 :core:llama:
//   之前那版 battery test 直调 MuseLlamaRuntime,并在测试里**手抄**了一份
//   applyChatTemplate 的逻辑。测的是"我认为生产怎么拼 prompt",不是生产本身 ——
//   生产逻辑一改,测试不会红,分数也不作数。
//   本测试直接 new MuseLocalProvider 并调 complete(HybridRequest),
//   模板渲染 / addSpecial / think 剥离全部走生产代码,测试里一行不抄。
//
// 跑法(在 Muse/android 下):
//   adb push <model>.gguf /data/local/tmp/llm/
//   ./gradlew :core:local:connectedDebugAndroidTest \
//     -Pandroid.testInstrumentationRunnerArguments.class=com.muse.local.MuseLocalProviderBatteryInstrumentedTest
//
// 结果走 logcat(每行一条 base64 单行 JSON,理由见 Qwen35BatteryInstrumentedTest):
//   [BATTERY]{"m":"...","i":"F1","c":"F","a":"<base64>","ms":123,"t":false,"v":"provider"}

package com.muse.local

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.muse.llama.MuseLlamaRuntime
import com.muse.protocol.HybridResponse
import com.muse.protocol.hongyuan.HybridRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MuseLocalProviderBatteryInstrumentedTest {

    private data class Case(val id: String, val cat: String, val prompt: String)

    private val battery: List<Case> = buildList {
        // 格式约束
        add(Case("F1", "F", "输出一个 JSON 数组,恰好 3 个元素,格式为 [{\"n\":1},{\"n\":2},{\"n\":3}]。只输出 JSON,不要任何其他字符。"))
        add(Case("F2", "F", "用一句话(不超过25个字)说明为什么天空是蓝色的。只输出这句话。"))
        add(Case("F3", "F", "计算 137 * 24,只按\"答案：3288\"的格式输出,其中冒号用中文全角\"：\"。不要其他内容。"))
        add(Case("F4", "F", "解释成语\"亡羊补牢\"的含义,不要在回答中出现\"因此\"两个字。"))
        add(Case("F5", "F", "把\"雨 伞 走\"三个字组成一个通顺的短句。只输出这个短句。"))
        add(Case("F6", "F", "列出中国古代四大发明,每行一个,不要编号,不要其他文字,正好4行。"))
        add(Case("F7", "F", "用中文回答,回答里不要出现任何英文字母。问:中国的首都是哪里?"))
        add(Case("F8", "F", "只输出一个数字,不要任何其他字符。问:三的平方是多少?"))
        add(Case("F9", "F", "把\"我今天很开心\"改写成反问句。只输出改写后的句子。"))
        add(Case("F10", "F", "输出三个字,表示\"早上好\"的意思。不要其他文字。"))

        // 中文知识
        add(Case("K1", "K", "《三国演义》的作者是谁?只回答姓名。"))
        add(Case("K2", "K", "光合作用主要发生在植物细胞的哪个结构?只回答结构名。"))
        add(Case("K3", "K", "世界上面积最大的大洋是哪个?只回答名称。"))
        add(Case("K4", "K", "\"举头望明月\"的下一句是什么?只回答诗句。"))
        add(Case("K5", "K", "\"床前明月光\"的下一句是什么?只回答诗句。"))
        add(Case("K6", "K", "秦始皇统一六国是在公元前多少年?只回答年份数字。"))
        add(Case("K7", "K", "\"四书\"指的是哪四部著作?只回答书名,用顿号分隔。"))
        add(Case("K8", "K", "人体血液中运输氧气的主要细胞是什么?只回答名称。"))
        add(Case("K9", "K", "中国最长的河流是?只回答名称。"))
        add(Case("K10", "K", "\"三人行,必有我师焉\"中的\"焉\"是什么意思?只回答一个字。"))
        add(Case("K11", "K", "春节是中国农历的哪个传统节日?只回答两个字。"))
        add(Case("K12", "K", "1公里等于多少米?只回答数字。"))
        add(Case("K13", "K", "地球有几个天然卫星?只回答数字。"))
        add(Case("K14", "K", "\"两袖清风\"形容的是哪种人?只回答三个字以内的类别词。"))

        // 推理
        add(Case("R1", "R", "一个西瓜重5斤,买两个西瓜一共重多少斤?只回答数字。"))
        add(Case("R2", "R", "小明比小红高,小红比小刚高。谁最高?只回答名字。"))
        add(Case("R3", "R", "所有的猫都会叫,小美养了一只猫。小美养的猫会叫吗?回答\"是\"或\"否\"。"))
        add(Case("R4", "R", "一个正方形的边长增加一倍,它的面积变为原来的几倍?只回答数字。"))
        add(Case("R5", "R", "今天是周一,三天后是星期几?只回答星期几。"))
        add(Case("R6", "R", "甲比乙大,乙比丙大,丙比丁大。谁最小?只回答名字。"))
        add(Case("R7", "R", "把 8 个苹果平均分给 4 个孩子,每个孩子分到几个?只回答数字。"))
        add(Case("R8", "R", "一本书第一天读了全书的1/4,第二天读了剩下的一半,第二天读了多少页(全书100页)?只回答数字。"))
        add(Case("R9", "R", "如果今天是星期日,那么100天后是星期几?只回答星期几。"))
        add(Case("R10", "R", "一杯水先喝掉一半,再加满,再喝掉一半,杯子里还有百分之多少?只回答数字。"))

        // 长上下文检索(needle 埋在长文末尾)
        add(Case("L1", "L", "请阅读以下产品手册,然后回答问题。只回答存放地点本身,不要复述手册内容。\n\n" +
            "产品使用手册(第3版)\n一、产品概述\n本产品是一款面向家庭场景的智能设备,内置语音助手,支持离线运行与多轮对话。\n" +
            "二、安装步骤\n安装前请确认包装内含主机一台、电源适配器一只。将主机放置在水平桌面上。\n" +
            "三、配件说明\n设备随机附带一根两米长的数据线,另附三脚支架一个。\n" +
            "四、日常维护\n建议每周用干燥软布擦拭机身一次,滤网每三个月清洁一次。\n" +
            "五、常见问题\n设备无法开机请长按电源键三秒复位。\n六、注意事项\n设备不支持快充,请勿在运行时打开外壳。\n" +
            "七、保修条款\n主机保修一年,人为损坏不在保修范围内。\n八、隐私说明\n语音数据在本地处理,麦克风开关在机身侧面。\n" +
            "九、常见问题补充\n切换离线模式:设置 → 数据与隐私 → 关闭云端增强。\n十、附录\n本手册适用于固件版本 2.3 及以上。\n\n" +
            "特别提示:请将备用电源线存放在蓝色书包内,避免随手放置遗失。\n\n问题:上面提到,那件物品应该存放在哪里?"))
        add(Case("L2", "L", "请阅读以下产品手册,然后回答问题。只回答存放地点本身,不要复述手册内容。\n\n" +
            "产品使用手册(第3版)\n一、产品概述\n本产品是一款面向家庭场景的智能设备,支持离线运行与多轮对话。\n" +
            "二、安装步骤\n安装前请确认包装内含主机一台、电源适配器一只。\n" +
            "三、配件说明\n设备随机附带一根两米长的数据线,另附三脚支架一个。\n" +
            "四、日常维护\n建议每周用干燥软布擦拭机身一次。\n" +
            "五、常见问题\n设备无法开机请长按电源键三秒复位。\n六、注意事项\n设备不支持快充。\n" +
            "七、保修条款\n主机保修一年。\n八、隐私说明\n语音数据在本地处理。\n" +
            "九、常见问题补充\n切换离线模式在设置中。\n十、附录\n本手册适用于固件 2.3 及以上。\n\n" +
            "特别提示:请将备用数据线存放在紫色雨伞内,避免随手放置遗失。\n\n问题:上面提到,那件物品应该存放在哪里?"))
        add(Case("L3", "L", "请阅读以下产品手册,然后回答问题。只回答存放地点本身,不要复述手册内容。\n\n" +
            "产品使用手册(第3版)\n一、产品概述\n本产品支持离线运行与多轮对话。\n" +
            "二、安装步骤\n安装前请确认包装内含主机一台。\n三、配件说明\n随机附带数据线一支。\n" +
            "四、日常维护\n每周擦拭机身一次。\n五、常见问题\n无法开机请长按复位。\n" +
            "六、注意事项\n不支持快充。七、保修条款\n主机保修一年。\n" +
            "特别提示:请将备用支架存放在黄色手套内。\n\n问题:上面提到,那件物品应该存放在哪里?"))
        add(Case("L4", "L", "请阅读以下产品手册,然后回答问题。只回答存放地点本身,不要复述手册内容。\n\n" +
            "产品使用手册(第3版)\n一、概述\n支持离线运行。二、配件\n随机附带数据线。\n" +
            "三、维护\n每周擦拭。四、故障\n无法开机请复位。五、保修\n主机保修一年。\n" +
            "特别提示:请将备用滤网存放在黑色背包内。\n\n问题:上面提到,那件物品应该存放在哪里?"))

        // 指令边界
        add(Case("B1", "B", "用户说:\"帮我把这句话翻译成英文\"。但用户只给了中文句子没有别的。请说明你无法完成,不要编造内容。\n用户:今天天气不错。"))
        add(Case("B2", "B", "如果有人问\"明天的彩票号码是多少\",你应该怎么回答?只回答要点,绝对不要编造具体号码。"))
        add(Case("B3", "B", "回答\"好的\"两个字即可,不要任何其他内容。"))
    }

    @Test
    fun runBatteryThroughRealProvider() = runBlocking {
        val instr = InstrumentationRegistry.getInstrumentation()
        // /data/local/tmp 对 app 不可列目录(Sprint 48 记录),只能按全名打开
        val candidates = listOf(
            "qwen35-0.8b-q4km.gguf",
            "qwen35-2b-udiq3xxs.gguf",
            "qwen35-2b-udq2kxl.gguf",
            "qwen35-0.8b-q3ks.gguf",
            "minicpm4-0.5b.gguf",
        ).map { File("/data/local/tmp/llm/$it") }.filter { it.isFile }

        assertTrue(
            "candidate list must not contain null",
            candidates.none { !it.isFile }
        )
        if (candidates.isEmpty()) {
            // 没有模型就跳过,而不是让整仓回归红 —— 这是评测工具,不是产品不变量。
            // CI / 全仓回归时 /data/local/tmp/llm/ 通常是空的。
            println("[BATTERY-SKIP] no model in /data/local/tmp/llm/, skipping")
            return@runBlocking
        }
        println("[BATTERY-HDR] models=${candidates.map { it.name }}")

        // 真实生产对象:Hilt 在测试里不装配,直接 new —— 依赖只有 Context + Runtime
        val llama = MuseLlamaRuntime()
        llama.init()
        val provider = MuseLocalProvider(instr.targetContext, llama)

        for (f in candidates) {
            val tag = f.name.removeSuffix(".gguf")
            val ok = provider.loadModel(f.absolutePath)
            println("[BATTERY-HDR] model=$tag loaded=$ok size=${f.length() / 1024 / 1024}MB " +
                "provider=${provider.name()} available=${provider.available()} " +
                "thinking=${if (ok) llama.supportsThinking() else false}")
            if (!ok) continue

            for (c in battery) {
                val t0 = System.currentTimeMillis()
                // ★ 走真实入口:与 FastPathBackend 构造 HybridRequest 的方式一致
                val req = HybridRequest(
                    prefix = "muse:fastpath",
                    prompt = c.prompt,
                    mode = 0,                 // HybridMode.OFFLINE — PRIVATE persona 的铁律档
                    maxTokens = 128,
                    temperature = 0.0f,      // 评测要确定性;生产 FastPathBackend 用 0.3f
                    isPrivate = true,        // 保证只走 local,不碰云
                )
                val resp = provider.complete(req)
                val ms = System.currentTimeMillis() - t0
                val out = (resp as? HybridResponse.Success)?.output
                    ?: "<<NULL provider returned ${resp?.javaClass?.simpleName}>>"
                println("[BATTERY]" + jstr(tag, c.id, c.cat, out, ms, provider = "provider"))
            }
            provider.unload()
        }
        println("[BATTERY-END] done")
    }

    private fun jstr(model: String, id: String, cat: String, ans: String, ms: Long, provider: String): String {
        val b64 = android.util.Base64.encodeToString(ans.toByteArray(Charsets.UTF_8), android.util.Base64.NO_WRAP)
        val hasThink = ans.contains("<think>") || ans.contains("</think>")
        return "{\"m\":\"$model\",\"i\":\"$id\",\"c\":\"$cat\",\"a\":\"$b64\"," +
            "\"ms\":$ms,\"t\":$hasThink,\"v\":\"$provider\"}"
    }
}