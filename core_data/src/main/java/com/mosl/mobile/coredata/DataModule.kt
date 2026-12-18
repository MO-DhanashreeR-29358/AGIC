package com.mosl.mobile.coredata

import com.mosl.mobile.coredata.interceptor.EncryptionInterceptor
import com.mosl.mobile.coredata.util.CertPinProvider
import com.mosl.mobile.coredata.util.HttpListenerFactory
import com.mosl.mobile.coredata.util.interceptors.ApiFileLoggingInterceptor
import com.mosl.mobile.coredata.util.interceptors.CacheInterceptor
import com.mosl.mobile.coredata.util.interceptors.HeaderInterceptor
import com.mosl.mobile.coredata.util.interceptors.TokenAuthInterceptor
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
                .readTimeout(20, TimeUnit.SECONDS)
                .connectTimeout(20, TimeUnit.SECONDS)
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
        tokenAuthInterceptor: TokenAuthInterceptor,
        encryptionInterceptor: EncryptionInterceptor,
        apiFileLoggingInterceptor: ApiFileLoggingInterceptor
    ): OkHttpClient {
        return okHttpClient.newBuilder()
            .addInterceptor(headerInterceptor)
            // Before encryption: adds the token header to the plain request, reads IsTokenExpired/Token from the decrypted response.
            .addInterceptor(tokenAuthInterceptor)
            .addInterceptor(encryptionInterceptor)
            .addInterceptor(apiFileLoggingInterceptor)
            .build()
    }


}