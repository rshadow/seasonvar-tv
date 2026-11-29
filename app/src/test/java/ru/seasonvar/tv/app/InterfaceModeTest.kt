package ru.seasonvar.tv.app

import org.junit.Assert.assertEquals
import org.junit.Test

class InterfaceModeTest {
    @Test fun televisionSignalsTakePriorityOverTouch() {
        assertEquals(InterfaceMode.TELEVISION, InterfaceMode.AUTOMATIC.resolved(true, false, true))
        assertEquals(InterfaceMode.TELEVISION, InterfaceMode.AUTOMATIC.resolved(false, true, true))
    }

    @Test fun touchSelectsMobileWithoutTelevisionSignals() {
        assertEquals(InterfaceMode.MOBILE, InterfaceMode.AUTOMATIC.resolved(false, false, true))
    }

    @Test fun unknownDeviceUsesTelevision() {
        assertEquals(InterfaceMode.TELEVISION, InterfaceMode.AUTOMATIC.resolved(false, false, false))
    }

    @Test fun manualSelectionHasPriority() {
        assertEquals(InterfaceMode.TELEVISION, InterfaceMode.TELEVISION.resolved(false, false, true))
        assertEquals(InterfaceMode.MOBILE, InterfaceMode.MOBILE.resolved(true, true, false))
    }
}
