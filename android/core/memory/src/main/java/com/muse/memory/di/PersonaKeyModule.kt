// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaKeyModule — 声明 PersonaKeyDeleter 多绑定集合(可为空集)

package com.muse.memory.di

import com.muse.memory.repo.PersonaKeyDeleter
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.Multibinds

@Module
@InstallIn(SingletonComponent::class)
abstract class PersonaKeyModule {

    @Multibinds
    abstract fun personaKeyDeleters(): Set<PersonaKeyDeleter>
}
