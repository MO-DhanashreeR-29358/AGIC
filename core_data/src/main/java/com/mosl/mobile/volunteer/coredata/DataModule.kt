package com.mosl.mobile.volunteer.coredata

import com.mosl.mobile.volunteer.coredata.interceptor.EncryptionInterceptor
import com.mosl.mobile.volunteer.coredata.util.CertPinProvider
import com.mosl.mobile.volunteer.coredata.util.HttpListenerFactory
import com.mosl.mobile.volunteer.coredata.util.interceptors.ApiFileLoggingInterceptor
import com.mosl.mobile.volunteer.coredata.util.interceptors.CacheInterceptor
import com.mosl.mobile.volunteer.coredata.util.interceptors.HeaderInterceptor
import dagger.Module
import dagger.Provides
import mosl.trading.annotation.InternalAPIClient
import okhttp3.Cache
import okhttp3.CertificatePinner
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
class DataModule {


    companion object {
        fun createOkHttpClient(pinner: CertificatePinner?): OkHttpClient.Builder {
            val builder = OkHttpClient.Builder()
                .readTimeout(300, TimeUnit.SECONDS)
                .connectTimeout(300, TimeUnit.SECONDS)
                .writeTimeout(300, TimeUnit.SECONDS)
//            if (pinner != null) {
//                builder.certificatePinner(pinner)
//            }
            return builder
        }
    }


    @Provides
    @Singleton
    @Named("BaseOkClient")
    internal fun provideBaseOkHttpClient(
        cacheInterceptor: CacheInterceptor,
        listenerFactory: HttpListenerFactory,
        okHttpCache: Cache,
        pinProvider: CertPinProvider
    ): OkHttpClient {
        return createOkHttpClient(pinProvider.getPinner())
            .addNetworkInterceptor(cacheInterceptor)
            .cache(okHttpCache)
            .eventListenerFactory(listenerFactory)
            .build()
    }

    @Provides
    @Singleton
    internal fun provideOkHttpClient(
        @Named("BaseOkClient") okHttpClient: OkHttpClient,
        encryptionInterceptor: EncryptionInterceptor,
        apiFileLoggingInterceptor: ApiFileLoggingInterceptor
    ): OkHttpClient {
        return okHttpClient.newBuilder()
            .addInterceptor(encryptionInterceptor)
            .addInterceptor(apiFileLoggingInterceptor)
            .build()
    }

    @Provides
    @Singleton
    @InternalAPIClient
    internal fun provideInternalAPIOkHttpClient(
        @Named("BaseOkClient") okHttpClient: OkHttpClient,
        headerInterceptor: HeaderInterceptor,
        encryptionInterceptor: EncryptionInterceptor,
        apiFileLoggingInterceptor: ApiFileLoggingInterceptor
    ): OkHttpClient {
        return okHttpClient.newBuilder()
            .addInterceptor(headerInterceptor)
            .addInterceptor(encryptionInterceptor)
            .addInterceptor(apiFileLoggingInterceptor)
            .build()
    }


}