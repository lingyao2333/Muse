// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project

package com.muse.inference

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class InferenceBindingModule {

    @Binds
    abstract fun bindNetworkStatusMonitor(
        impl: ConnectivityNetworkStatusMonitor,
    ): NetworkStatusMonitor
}
