package com.icecheat.opmatica.client.view3d;

/** Position and direction of the viewer. Yaw 0 looks south and pitch 90 looks straight down, like in Minecraft. */
public record Camera(double x, double y, double z, float yaw, float pitch, float fieldOfView) {

    /** Direction of the ray through a point of the picture. {@code right} and {@code up} run from -1 to 1. */
    public double[] ray(double right, double up, double aspect) {
        double[] ray = new double[3];
        new Rays(this, aspect).ray(right, up, ray);
        return ray;
    }

    /** All rays of one picture. Sines and cosines are the same for each of them. */
    static final class Rays {
        private final double cosYaw, sinYaw, cosPitch, sinPitch, half, aspect;

        Rays(Camera camera, double aspect) {
            double yawRadians = Math.toRadians(camera.yaw), pitchRadians = Math.toRadians(camera.pitch);
            cosYaw = Math.cos(yawRadians);
            sinYaw = Math.sin(yawRadians);
            cosPitch = Math.cos(pitchRadians);
            sinPitch = Math.sin(pitchRadians);
            half = Math.tan(Math.toRadians(camera.fieldOfView) / 2);
            this.aspect = aspect;
        }

        /** Writes the direction into {@code ray}. */
        void ray(double right, double up, double[] ray) {
            double r = right * half * aspect, u = up * half;
            double dx = -sinYaw * cosPitch - cosYaw * r - sinYaw * sinPitch * u;
            double dy = -sinPitch + cosPitch * u;
            double dz = cosYaw * cosPitch - sinYaw * r + cosYaw * sinPitch * u;
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            ray[0] = dx / length;
            ray[1] = dy / length;
            ray[2] = dz / length;
        }
    }

    /** Where a point is in the picture, in the same way as for {@link #ray}, and how far away it is. Null when it is behind the viewer. */
    public double[] project(double px, double py, double pz, double aspect) {
        double yawRadians = Math.toRadians(yaw), pitchRadians = Math.toRadians(pitch);
        double cosYaw = Math.cos(yawRadians), sinYaw = Math.sin(yawRadians);
        double cosPitch = Math.cos(pitchRadians), sinPitch = Math.sin(pitchRadians);
        double half = Math.tan(Math.toRadians(fieldOfView) / 2);
        double dx = px - x, dy = py - y, dz = pz - z;
        double depth = -sinYaw * cosPitch * dx - sinPitch * dy + cosYaw * cosPitch * dz;
        if (depth < 0.05) return null;
        double right = -cosYaw * dx - sinYaw * dz;
        double up = -sinYaw * sinPitch * dx + cosPitch * dy + cosYaw * sinPitch * dz;
        return new double[]{right / (depth * half * aspect), up / (depth * half), depth};
    }

    /** Camera on a sphere around a point. */
    public static Camera orbit(double targetX, double targetY, double targetZ, double distance, float yaw, float pitch,
                               float fieldOfView) {
        double[] forward = new Camera(0, 0, 0, yaw, pitch, fieldOfView).ray(0, 0, 1);
        return new Camera(targetX - forward[0] * distance, targetY - forward[1] * distance, targetZ - forward[2] * distance,
                yaw, pitch, fieldOfView);
    }
}
