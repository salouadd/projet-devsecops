package com.neobank.mobile.feature.update.di

import com.neobank.mobile.feature.update.util.AndroidApkIdentityReader
import com.neobank.mobile.feature.update.util.ApkIdentityReader
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
interface ApkVerificationModule {
    @Binds
    fun bindApkIdentityReader(reader: AndroidApkIdentityReader): ApkIdentityReader
}
