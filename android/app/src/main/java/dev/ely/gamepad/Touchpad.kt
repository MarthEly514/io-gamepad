package dev.ely.gamepad

import kotlin.math.hypot

/**
 * The PlayStation touchpad: sliding moves the PC's pointer, a tap clicks, and holding still first
 * keeps the button down, for dragging. [slop] is how far (in pixels) a finger may stray and still tap.
 */
class Touchpad(private val countsPerPixel: Float, private val slop: Float) {
    private var totalX = 0.0
    private var totalY = 0.0
    private var lastX = 0f
    private var lastY = 0f
    private var moved = false

    /** Total travel. Only differences mean anything, so a lost packet costs no movement. */
    val x get() = totalX.toInt()
    val y get() = totalY.toInt()
    var pressed = false
        private set

    fun down(px: Float, py: Float) {
        lastX = px
        lastY = py
        moved = false
        pressed = false
    }

    fun move(px: Float, py: Float) {
        if (moved) {
            totalX += (px - lastX) * countsPerPixel
            totalY += (py - lastY) * countsPerPixel
        } else if (hypot(px - lastX, py - lastY) < slop) {
            return
        }
        moved = true
        lastX = px
        lastY = py
    }

    /** The finger has been down for a while. */
    fun hold() {
        if (!moved) pressed = true
    }

    /** Returns true for a tap, which stays pressed until [release]. */
    fun up(): Boolean {
        val tap = !moved && !pressed
        pressed = tap
        return tap
    }

    fun release() {
        pressed = false
    }
}
