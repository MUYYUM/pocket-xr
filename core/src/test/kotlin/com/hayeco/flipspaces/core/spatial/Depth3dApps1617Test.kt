package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.17: AI 3D per app, off for the pictures that read better flat, kept across Space starts. */
class Depth3dApps1617Test {

    @Test
    fun everyAppStartsOn() {
        val apps = Depth3dApps()
        assertFalse(apps.isOff("com.android.chrome"))
    }

    @Test
    fun anAppTurnedOffIsOffAndTheOthersAreNot() {
        val apps = Depth3dApps()
        apps.set("com.android.chrome", true)
        assertTrue(apps.isOff("com.android.chrome"))
        assertFalse(apps.isOff("com.google.android.youtube"))
    }

    @Test
    fun anAppTurnedOnAgainIsOn() {
        val apps = Depth3dApps()
        apps.set("com.android.chrome", true)
        apps.set("com.android.chrome", false)
        assertFalse(apps.isOff("com.android.chrome"))
        assertEquals("", apps.encode())
    }

    @Test
    fun theSavedListComesBackOneAppALine() {
        val apps = Depth3dApps()
        apps.set("com.android.chrome", true)
        apps.set("com.google.android.gm", true)
        val again = Depth3dApps(apps.encode())
        assertTrue(again.isOff("com.android.chrome"))
        assertTrue(again.isOff("com.google.android.gm"))
        assertFalse(again.isOff("com.google.android.youtube"))
    }

    @Test
    fun blankLinesAndPaddingAreIgnored() {
        val apps = Depth3dApps("\n  com.android.chrome  \n\n")
        assertEquals(1, apps.encode().lines().count { it.isNotEmpty() })
        assertTrue(apps.isOff("com.android.chrome"))
    }
}
