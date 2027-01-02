/*
 * Copyright 2027 AdNotFound
 *
 * This file is part of EhViewer
 *
 * EhViewer is free software: you can redistribute it and/or
 * modify it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * EhViewer is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of MERCHANTABILITY
 * or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License along with EhViewer.
 * If not, see <https://www.gnu.org/licenses/>.
 */
package com.hippo.ehviewer.ui.scene

import androidx.fragment.app.FragmentManager
import com.google.android.material.datepicker.CalendarConstraints
import com.google.android.material.datepicker.CalendarConstraints.DateValidator
import com.google.android.material.datepicker.CompositeDateValidator
import com.google.android.material.datepicker.DateValidatorPointBackward
import com.google.android.material.datepicker.DateValidatorPointForward
import com.google.android.material.datepicker.MaterialDatePicker
import com.hippo.ehviewer.R
import com.hippo.util.toEpochMillis
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.todayIn
import kotlin.time.Clock

private val EH_EPOCH_DATE = LocalDate(2007, 3, 21)

internal fun showGoToDatePicker(
    fragmentManager: FragmentManager,
    onDateSelected: (Long) -> Unit,
) {
    val yesterday = Clock.System.todayIn(TimeZone.UTC).minus(1, DateTimeUnit.DAY)
    val initialMillis = EH_EPOCH_DATE.toEpochMillis()
    val yesterdayMillis = yesterday.toEpochMillis()
    val listValidators = ArrayList<DateValidator>(2).apply {
        add(DateValidatorPointForward.from(initialMillis))
        add(DateValidatorPointBackward.before(yesterdayMillis))
    }
    val constraints = CalendarConstraints.Builder()
        .setStart(initialMillis)
        .setEnd(yesterdayMillis)
        .setValidator(CompositeDateValidator.allOf(listValidators))
        .build()
    val datePicker = MaterialDatePicker.Builder.datePicker()
        .setCalendarConstraints(constraints)
        .setTitleText(R.string.go_to)
        .setSelection(yesterdayMillis)
        .build()
    datePicker.show(fragmentManager, "date-picker")
    datePicker.addOnPositiveButtonClickListener { v: Long? ->
        v?.let(onDateSelected)
    }
}
