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

/**
 * What the bridge sends Pocket XR. Samples come in small batches ([n] samples a call). Every sample's first time is
 * System.nanoTime() in the bridge when the SDK handed it over; both apps read the same monotonic clock, so Pocket XR can
 * use it as its own.
 */
oneway interface IGlassesBridgeCallback {
    /**
     * Motion sensor samples. [hostNs] and [deviceTime] hold n values (deviceTime is the SDK's own stamp, for the logs);
     * [values] holds 6 a sample: gyro x, y, z in rad/s, then accelerometer x, y, z as the SDK gives them, in the sensor's
     * axes.
     */
    void imu(in long[] hostNs, in long[] deviceTime, in float[] values, int n);

    /**
     * 6DoF glasses: the SDK's tracked pose. [values] holds 7 a sample: position x, y, z in metres, then rotation
     * w, x, y, z, in OpenGL axes (x right, y up, z back). [status] holds n values: 0 stable, 1 unstable (just after the
     * start, or a sudden move).
     */
    void pose(in long[] hostNs, in float[] values, in int[] status, int n);

    /** The bridge's state changed: one line, word for word, and whether it is sending now. */
    void state(String line, boolean streaming);
}
