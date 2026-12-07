package com.mosl.mobile

import com.mosl.mobile.coredata.util.CertPinProvider
import okhttp3.CertificatePinner

object CertPinProviderImpl : CertPinProvider {
  override fun getPinner(): CertificatePinner? {
    return CertificatePinner.Builder()
        .add("uatapi.motilaloswal.com",
            "sha256/H+g1BLPmXnBqUJZfALPjVWEwC8eZ8YbUE2x77ELDzM8="
        )
        .add("maint.motilaloswal.com",
            "sha256/H+g1BLPmXnBqUJZfALPjVWEwC8eZ8YbUE2x77ELDzM8="
        )
        .add("*.motilaloswal.com",
            "sha256/zUIraRNo+4JoAYA7ROeWjARtIoN4rIEbCpfCRQT6N6A=",
            "sha256/r/mIkG3eEpVdm+u/ko/cwxzOMo1bk4TyHIlByibiA5E=",
            // New chain (Dec 2026): GlobalSign GCC R46 OV TLS CA 2025 (intermediate)
            "sha256/nZ4QsWxivBcuuFkI8dXgfa0Pb2o1sjZ8hKx6h+729xw=",
            // New chain (Dec 2026): GlobalSign Root R46 (backup)
            "sha256/rn+WLLnmp9v3uDP7GPqbcaiRdd+UnCMrap73yz3yu/w=")
        .build()
  }
}