package com.mosl.mobile.appuser.login

import com.mosl.app.core.exception.ServiceFailureException
import com.mosl.data.api.AGICApi
import com.mosl.data.api.fcmtoken.FcmTokenRequest
import com.mosl.data.api.login.LoginInfoResponse
import com.mosl.mobile.appuser.model.LoginRequest
import com.mosl.mobile.appuser.model.User
import com.mosl.mobile.appuser.model.mapToLoginRequest
import com.mosl.mobile.appuser.model.mapToLoginResponse
import com.mosl.mobile.appuser.token.AuthTokenManager
import io.reactivex.Completable
import io.reactivex.Observable
import io.reactivex.schedulers.Schedulers
import timber.log.Timber
import javax.inject.Inject

class LoginRepositoryImpl @Inject constructor(
    internal val agicApi: AGICApi,
    internal val userManager: UserManagerImpl,
    internal val userRepository: AppUserRepositoryImpl,
    internal val authTokenManager: AuthTokenManager
    ) : LoginRepository {
    override fun login(loginInfo: LoginRequest): Observable<User> {

        val loginInfoRequest = loginInfo.mapToLoginRequest()

        return agicApi.userLogin(loginInfoRequest).map { response ->
            val data = response.data
            if (!response.isSuccessful || data == null) {
                throw ServiceFailureException(response.message)
            }
            // Save Token + IsExpiredOn globally; used by TokenAuthInterceptor for every other API.
            authTokenManager.saveSession(
                userId = data.clientId,
                token = response.token,
                isExpiredOn = response.isExpiredOn
            )
            data.saveLoginResponse(response.isActive)
        }
    }

    fun LoginInfoResponse.saveLoginResponse(isActive: String?): User {
        val user = this.mapToLoginResponse(isActive)
        userManager.saveUser(user)
        return user
    }

    override fun logout(logoutInfo: FcmTokenRequest): Completable {
        return Completable.fromAction {
            if (userManager.isLoggedIn()) {
                val loggedOut = userRepository.logout(logoutInfo)
                    .onErrorReturnItem(false)
                    .blockingFirst()
                Timber.d("Logout Success : %s", loggedOut)
                userManager.doLogout()
            }
        }
            .subscribeOn(Schedulers.io())
    }

}