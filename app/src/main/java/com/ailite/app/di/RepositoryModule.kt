package com.ailite.app.di

import com.ailite.app.feature.settings.domain.repository.AIProviderRepository
import com.ailite.app.feature.settings.data.repository.AIProviderRepositoryImpl
import com.ailite.app.feature.credentials.domain.repository.CredentialRepository
import com.ailite.app.feature.credentials.data.repository.FileCredentialRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAIProviderRepository(
        aiProviderRepositoryImpl: AIProviderRepositoryImpl
    ): AIProviderRepository

    @Binds
    @Singleton
    abstract fun bindCredentialRepository(
        fileCredentialRepository: FileCredentialRepository
    ): CredentialRepository
}
