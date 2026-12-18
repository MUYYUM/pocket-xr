/*
 * Copyright 2026 Mike Haye
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package com.hayeco.pocketxr.bridge;

import android.os.Bundle;
import com.hayeco.pocketxr.bridge.IGlassesBridgeCallback;

/**
 * The Pocket XR Glasses Bridge's link: what Pocket XR calls. The bridge reads glasses through their maker's SDK and sends
 * the head's motion back through IGlassesBridgeCallback. Only Pocket XR may bind it (the LINK permission in the bridge's
 * manifest). This file is copied unchanged into Pocket XR; a new call raises VERSION and goes at the end.
 */
interface IGlassesBridge {
    /** 1: the first link. 2: setStereo and display. */
    int version();

    /**
     * What the bridge sees now. Keys:
     * "sdk" (String: the SDK's version, or "" in a build without it),
     * "found" (boolean: glasses on USB), "name" (String), "vendorId", "productId" (int),
     * "family" (String: "gen1", "gen2", "carina", or "" until opened),
     * "sixDof" (boolean: the glasses can track position; known from the product id),
     * "usbAccess" (boolean), "streaming" (boolean), "state" (String: one line, word for word),
     * "gyroUnitChecked" (boolean: false while the SDK's gyro unit has not been confirmed on glasses).
     */
    Bundle glasses();

    /**
     * Opens the glasses and starts sending to [callback], which replaces any earlier one. [imuHz] asks for a rate (the
     * nearest the glasses support is used); [sixDof] chooses 6DoF on glasses that have it. Returns null when started,
     * else why not, word for word (no glasses, no USB access yet: the bridge has asked Android, no SDK in this build).
     */
    String start(IGlassesBridgeCallback callback, int imuHz, boolean sixDof);

    /** Stops sending and lets go of the glasses. */
    void stop();

    /** 6DoF glasses: the current position and turn become the origin. False when there is nothing to recentre. */
    boolean recentre();

    /** 6DoF glasses: restarts the position tracking from scratch, for when it is lost. */
    boolean resetTracking();

    // ---- Version 2 ----

    /**
     * Switches the glasses to 3D side by side ([sbs] true) or 2D, through their maker's SDK. Works with or without a
     * stream running. Returns null when the glasses took it (or were already there), else why not, word for word. The
     * glasses' display then changes mode, which Android shows as a display change.
     */
    String setStereo(boolean sbs);

    /**
     * The glasses' display mode as their SDK reads it. Keys: "mode" (int, the SDK's own value, -1 when unread),
     * "width", "height", "hz" (int, 0 for a mode the bridge does not know), "sbs" (boolean: side by side 3D),
     * "state" (String: why it could not be read, "" when it was).
     */
    Bundle display();
}
