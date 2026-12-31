// SPDX-License-Identifier: Apache-2.0
// Copyright (c) 2026 Muse (灵犀) Project
//
// PersonaKeyBindingModule — 将 PersonaKeyStore.reset 绑定为 PersonaKeyDeleter(记忆 4.2)

package com.muse.persona

import com.muse.memory.repo.PersonaKeyDeleter
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet

@Module
@InstallIn(SingletonComponent::class)
object PersonaKeyBindingModule {

    @Provides
    @IntoSet
    fun providePersonaKeyDeleter(store: PersonaKeyStore): PersonaKeyDeleter =
        object : PersonaKeyDeleter {
            override suspend fun delete(personaId: String) {
                store.reset(personaId)
            }
        }
}
