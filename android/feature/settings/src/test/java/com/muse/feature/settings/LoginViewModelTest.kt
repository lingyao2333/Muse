// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// LoginViewModelTest — A 步(2026-09-10)新增
//
// 覆盖:
//   - submit 成功后**同时**写 AuthSessionStore + AuthSession(M4 sync token 真能注入的关键)
//   - signOut 同时清空两个状态(M5+ 切换账户用)
//   - 失败路径不写 AuthSession
//   - 校验失败(空 / 短 / 无数字)不调 LoginService
//
// 模式: mockk + Robolectric
//   - LoginService / AuthSessionStore / AuthSession 全部 mockk
//   - 测 LoginViewModel 这个无 Android 框架依赖的纯 ViewModel(不持有 Context)

package com.muse.feature.settings

import com.muse.crypto.AuthSessionStore
import com.muse.crypto.LoginResponse
import com.muse.crypto.LoginService
import com.muse.feature.sync.api.AuthSession
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class LoginViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var loginService: LoginService
    private lateinit var authSessionStore: AuthSessionStore
    private lateinit var authSession: AuthSession
    private lateinit var viewModel: LoginViewModel

    /** 测试用 LoginResponse — 与 M4.5-A e2e 真实 server 返的 shape 一致 */
    private val TEST_RESP = LoginResponse(
        access_token = "test-access-token",
        refresh_token = "test-refresh-token",
        user_id = "test-user-id",
        device_id = "test-device-id",
        expires_in = 3600,
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        loginService = mockk(relaxed = false)
        authSessionStore = mockk(relaxed = false)
        authSession = mockk(relaxed = false)
        every { authSessionStore.setLastResponse(any()) } returns Unit
        every { authSessionStore.clear() } returns Unit
        every { authSession.update(any()) } returns Unit
        viewModel = LoginViewModel(loginService, authSessionStore, authSession)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // ============================================================
    // A 步核心:submit 成功 → 同时写 AuthSessionStore + AuthSession
    // ============================================================

    @Test
    fun `submit success writes LoginResponse to both AuthSessionStore and AuthSession`() = runTest(testDispatcher) {
        // **A 步关键断言**:LoginService 返回成功后,VM 必须同时写两个状态
        coEvery { loginService.login("alice@example.com", any()) } returns Result.success(TEST_RESP)

        viewModel.email = "alice@example.com"
        viewModel.password = "secret123"
        viewModel.isRegisterMode = false
        viewModel.submit()
        advanceUntilIdle()

        // **断言 1**:AuthSessionStore.setLastResponse 被调 1 次,内容 = TEST_RESP
        val storeSlot = slot<LoginResponse>()
        verify(exactly = 1) { authSessionStore.setLastResponse(capture(storeSlot)) }
        assertEquals(TEST_RESP, storeSlot.captured)

        // **断言 2**:AuthSession.update 被调 1 次,内容 = State(access_token=..., refresh_token=..., ...)
        val sessionSlot = slot<AuthSession.State>()
        verify(exactly = 1) { authSession.update(capture(sessionSlot)) }
        assertEquals(TEST_RESP.access_token, sessionSlot.captured.accessToken)
        assertEquals(TEST_RESP.refresh_token, sessionSlot.captured.refreshToken)
        assertEquals(TEST_RESP.user_id, sessionSlot.captured.userId)
        assertEquals(TEST_RESP.device_id, sessionSlot.captured.deviceId)

        // **断言 3**:errorMessage 没被设(成功路径)
        assertNull(viewModel.errorMessage)
    }

    @Test
    fun `submit register success also writes both states (same path as login)`() = runTest(testDispatcher) {
        // **A 步**:register / login 走同一逻辑路径,都要写两个状态
        coEvery { loginService.register("bob@example.com", any()) } returns Result.success(TEST_RESP)

        viewModel.email = "bob@example.com"
        viewModel.password = "secret123"
        viewModel.isRegisterMode = true
        viewModel.submit()
        advanceUntilIdle()

        verify(exactly = 1) { authSessionStore.setLastResponse(TEST_RESP) }
        verify(exactly = 1) { authSession.update(any<AuthSession.State>()) }
    }

    @Test
    fun `submit failure does NOT write either state`() = runTest(testDispatcher) {
        // **A 步边界**:登录失败(token 错 / 网络断),绝不能污染 AuthSession
        coEvery { loginService.login(any(), any()) } returns Result.failure(RuntimeException("401 unauthorized"))

        viewModel.email = "eve@example.com"
        viewModel.password = "wrongpass1"
        viewModel.isRegisterMode = false
        viewModel.submit()
        advanceUntilIdle()

        // **断言**:两个 set / update 都没被调
        verify(exactly = 0) { authSessionStore.setLastResponse(any()) }
        verify(exactly = 0) { authSession.update(any()) }

        // **断言**:errorMessage 被设
        assertNotNull(viewModel.errorMessage)
        assertEquals("401 unauthorized", viewModel.errorMessage)
    }

    // ============================================================
    // 输入校验
    // ============================================================

    @Test
    fun `submit rejects blank email`() = runTest(testDispatcher) {
        viewModel.email = ""
        viewModel.password = "secret123"
        viewModel.submit()
        advanceUntilIdle()

        assertEquals("Email + password required", viewModel.errorMessage)
        coVerify(exactly = 0) { loginService.login(any(), any()) }
        verify(exactly = 0) { authSessionStore.setLastResponse(any()) }
    }

    @Test
    fun `submit rejects password shorter than 8 chars`() = runTest(testDispatcher) {
        viewModel.email = "alice@example.com"
        viewModel.password = "short1"  // 6 chars
        viewModel.submit()
        advanceUntilIdle()

        assertEquals("Password must be at least 8 chars", viewModel.errorMessage)
        coVerify(exactly = 0) { loginService.login(any(), any()) }
    }

    @Test
    fun `submit rejects password without digit`() = runTest(testDispatcher) {
        viewModel.email = "alice@example.com"
        viewModel.password = "nodigitpw"  // 9 chars but no digit
        viewModel.submit()
        advanceUntilIdle()

        assertEquals("Password must contain at least one digit", viewModel.errorMessage)
        coVerify(exactly = 0) { loginService.login(any(), any()) }
    }

    // ============================================================
    // signOut
    // ============================================================

    @Test
    fun `signOut clears both AuthSessionStore and AuthSession`() {
        // **A 步**:M5+ 切换账户入口 — signOut 必须同时清空两个状态
        viewModel.signOut()

        verify(exactly = 1) { authSessionStore.clear() }
        verify(exactly = 1) { authSession.update(AuthSession.State()) }  // 空 State
    }

    // ============================================================
    // onSuccess callback 链路(MnemonicBackupScreen 跳 main 的钩子)
    // ============================================================

    @Test
    fun `submit success invokes onSuccess callback with LoginResponse`() = runTest(testDispatcher) {
        // **Q 步链路**:LoginViewModel.onSuccess 由 SettingsNav 注入 → navigate("mnemonic_backup")
        coEvery { loginService.login(any(), any()) } returns Result.success(TEST_RESP)

        var received: LoginResponse? = null
        viewModel.onSuccess = { received = it }

        viewModel.email = "alice@example.com"
        viewModel.password = "secret123"
        viewModel.submit()
        advanceUntilIdle()

        assertEquals(TEST_RESP, received)
    }
}
