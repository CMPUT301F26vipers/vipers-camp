/*
 * NotificationTarget.kt
 * Where tapping a notification in the inbox takes the user (T-13, mockup E10).
 * Never stored; Notification.target works it out from the notification's type and IDs.
 * Known issues: none. OpenThread opens the Messages screen (US 02.12.01). OpenReservation opens
 * the reservation details screen (US 01.05.01). OpenReserve opens the Reserve screen (01.04.01).
 */
package com.example.vipers.domain.model

/** The screen a tapped [Notification] opens (T-13). */
sealed class NotificationTarget {

    /** The Reserve screen for the lottery [lotteryId] the user won (US 01.04.01, T-13). */
    data class OpenReserve(val lotteryId: String) : NotificationTarget()

    /** The details of the reservation [reservationId] (T-13). */
    data class OpenReservation(val reservationId: String) : NotificationTarget()

    /** The message thread of the reservation [reservationId] (T-13). */
    data class OpenThread(val reservationId: String) : NotificationTarget()

    /** The details of the campsite [campsiteId] (T-13). */
    data class OpenCampsite(val campsiteId: String) : NotificationTarget()

    /** The details of the lottery [lotteryId] (e.g. a cross-owner lottery invite, US 02.04.08). */
    data class OpenLottery(val lotteryId: String) : NotificationTarget()
}
