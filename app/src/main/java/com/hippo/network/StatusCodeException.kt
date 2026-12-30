/*
 * Copyright 2016 Hippo Seven
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.hippo.network

import com.hippo.ehviewer.EhApplication
import com.hippo.ehviewer.R

class StatusCodeException(val responseCode: Int) : Exception() {
    override val message: String = messageForCode(responseCode)

    val isIdentifiedResponseCode: Boolean
        get() = DEFAULT_ERROR_MESSAGE != message

    override fun getLocalizedMessage(): String = message

    companion object {
        private const val DEFAULT_ERROR_MESSAGE = "Error response code"

        // Resolved on demand so in-process language changes take effect immediately
        private fun messageForCode(code: Int): String {
            val resId = when (code) {
                400 -> R.string.error_status_code_400
                401 -> R.string.error_status_code_401
                402 -> R.string.error_status_code_402
                403 -> R.string.error_status_code_403
                404 -> R.string.error_status_code_404
                405 -> R.string.error_status_code_405
                406 -> R.string.error_status_code_406
                407 -> R.string.error_status_code_407
                408 -> R.string.error_status_code_408
                409 -> R.string.error_status_code_409
                410 -> R.string.error_status_code_410
                411 -> R.string.error_status_code_411
                412 -> R.string.error_status_code_412
                413 -> R.string.error_status_code_413
                414 -> R.string.error_status_code_414
                415 -> R.string.error_status_code_415
                416 -> R.string.error_status_code_416
                417 -> R.string.error_status_code_417
                500 -> R.string.error_status_code_500
                501 -> R.string.error_status_code_501
                502 -> R.string.error_status_code_502
                503 -> R.string.error_status_code_503
                504 -> R.string.error_status_code_504
                505 -> R.string.error_status_code_505
                else -> return DEFAULT_ERROR_MESSAGE
            }
            return EhApplication.application.getString(resId)
        }
    }
}
