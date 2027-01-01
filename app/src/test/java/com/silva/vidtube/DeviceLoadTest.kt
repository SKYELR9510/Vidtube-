package com.silva.vidtube

import com.silva.vidtube.data.DeviceLoad
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLoadTest {

    @Test
    fun frescoNoFrenaNada() {
        assertFalse(DeviceLoad.isBusy(0, 330, 0.3f, 80, false))
        assertFalse(DeviceLoad.isHot(0, 330, 0.3f))
    }

    @Test
    fun bateriaTibiaFrenaElTrabajoDeFondo() {
        // Android todavía no avisa (estado 0), pero la batería ya está a 39,5 °C
        assertTrue(DeviceLoad.isBusy(0, 395, 0f, 80, false))
        assertFalse(DeviceLoad.isHot(0, 395, 0f))
    }

    @Test
    fun bateriaCalienteBajaLaCalidad() {
        assertTrue(DeviceLoad.isHot(0, 425, 0f))
    }

    @Test
    fun avisoLeveDeAndroidFrenaElFondo() {
        assertTrue(DeviceLoad.isBusy(1, 300, 0f, 80, false))
        assertFalse(DeviceLoad.isHot(1, 300, 0f))
        assertTrue(DeviceLoad.isHot(2, 300, 0f))
    }

    @Test
    fun margenTermicoCercaDelLimite() {
        assertTrue(DeviceLoad.isBusy(0, 300, 0.8f, 80, false))
        assertFalse(DeviceLoad.isHot(0, 300, 0.8f))
        assertTrue(DeviceLoad.isHot(0, 300, 0.95f))
    }

    @Test
    fun bateriaBajaSinCargar() {
        assertTrue(DeviceLoad.isBusy(0, 300, 0f, 12, false))
        assertFalse(DeviceLoad.isBusy(0, 300, 0f, 12, true))
    }
}
