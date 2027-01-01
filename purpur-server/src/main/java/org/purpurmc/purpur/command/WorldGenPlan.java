package org.purpurmc.purpur.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.UUID;

final class WorldGenPlan {
    enum Shape {
        SQUARE, RECTANGLE, CIRCLE, ELLIPSE, TRIANGLE, DIAMOND, PENTAGON, HEXAGON, STAR,
        OCTAGON, TRAPEZOID, SEMICIRCLE, CROSS, CORRIDOR
    }

    enum Method {
        REGION, CENTER, SPIRAL, ROWS, TWO_ENDS, ONE_END, RANDOM, COLUMNS, SNAKE, OUTSIDE_IN, CHECKERBOARD, LOCALITY
    }

    record Anchor(UUID world, int x, int z) {}
    record Target(UUID world, int x, int z) {}
    record Bounds(int minX, int minZ, int maxX, int maxZ) { // upper bounds are exclusive
        int minChunkX() { return Math.floorDiv(minX, 16); }
        int minChunkZ() { return Math.floorDiv(minZ, 16); }
        int maxChunkX() { return Math.floorDiv(maxX - 1, 16); }
        int maxChunkZ() { return Math.floorDiv(maxZ - 1, 16); }
        long candidates() { return (long) (maxChunkX() - minChunkX() + 1) * (maxChunkZ() - minChunkZ() + 1); }
    }

    static Bounds bounds(Anchor anchor, int width, int depth) {
        if (width <= 0 || depth <= 0) throw new IllegalArgumentException("Dimensions must be positive block counts.");
        long minX = (long) anchor.x - width / 2, minZ = (long) anchor.z - depth / 2;
        long maxX = minX + width, maxZ = minZ + depth;
        if (minX < -29_999_984 || minZ < -29_999_984 || maxX > 29_999_984 || maxZ > 29_999_984) {
            throw new IllegalArgumentException("Selection leaves the native world coordinate range.");
        }
        return new Bounds((int) minX, (int) minZ, (int) maxX, (int) maxZ);
    }

    static List<Target> create(List<Anchor> anchors, int width, int depth, Shape shape, Method method, int maxCandidates) {
        if (anchors.isEmpty()) throw new IllegalArgumentException("Select a loaded world.");
        if ((shape == Shape.SQUARE || shape == Shape.CIRCLE) && width != depth) {
            throw new IllegalArgumentException("Use rectangle or ellipse for unequal dimensions.");
        }
        List<Bounds> areas = new ArrayList<>(anchors.size());
        long count = 0;
        for (Anchor anchor : anchors) {
            Bounds area = bounds(anchor, width, depth);
            count += area.candidates();
            if (count > maxCandidates) throw new IllegalArgumentException("Selection exceeds the configured candidate chunk limit: " + maxCandidates);
            areas.add(area);
        }
        double[][] outline = switch (shape) {
            case TRIANGLE -> new double[][] {{0, -1}, {1, 1}, {-1, 1}};
            case DIAMOND -> new double[][] {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
            case TRAPEZOID -> new double[][] {{-.5, -1}, {.5, -1}, {1, 1}, {-1, 1}};
            case PENTAGON -> polygon(5, false);
            case HEXAGON -> polygon(6, false);
            case OCTAGON -> polygon(8, false);
            case STAR -> polygon(10, true);
            default -> null;
        };
        List<Target> result = new ArrayList<>();
        for (int i = 0; i < anchors.size(); i++) {
            Anchor anchor = anchors.get(i);
            Bounds area = areas.get(i);
            List<Target> world = new ArrayList<>();
            for (int z = area.minChunkZ(); z <= area.maxChunkZ(); z++) {
                for (int x = area.minChunkX(); x <= area.maxChunkX(); x++) {
                    double x1 = 2.0 * (Math.max(x * 16, area.minX) - area.minX) / width - 1;
                    double x2 = 2.0 * (Math.min((x + 1) * 16, area.maxX) - area.minX) / width - 1;
                    double z1 = 2.0 * (Math.max(z * 16, area.minZ) - area.minZ) / depth - 1;
                    double z2 = 2.0 * (Math.min((z + 1) * 16, area.maxZ) - area.minZ) / depth - 1;
                    if (intersects(shape, outline, x1, z1, x2, z2)) world.add(new Target(anchor.world, x, z));
                }
            }
            order(world, method, anchor);
            result.addAll(world);
        }
        return List.copyOf(result);
    }

    private static double[][] polygon(int size, boolean star) {
        double[][] points = new double[size][2];
        for (int i = 0; i < size; i++) {
            double angle = 2 * Math.PI * i / size - Math.PI / 2;
            double length = star && i % 2 != 0 ? .45 : 1;
            points[i][0] = Math.cos(angle) * length;
            points[i][1] = Math.sin(angle) * length;
        }
        return points;
    }

    private static boolean intersects(Shape shape, double[][] outline, double x1, double z1, double x2, double z2) {
        switch (shape) {
            case SQUARE, RECTANGLE, CORRIDOR: return true;
            case CIRCLE, ELLIPSE, SEMICIRCLE:
                if (shape == Shape.SEMICIRCLE) {
                    if (z2 < 0) return false;
                    z1 = Math.max(z1, 0);
                }
                double x = Math.max(x1, Math.min(0, x2));
                double z = Math.max(z1, Math.min(0, z2));
                return x * x + z * z <= 1;
            case CROSS: return x1 <= 1.0 / 3 && x2 >= -1.0 / 3 || z1 <= 1.0 / 3 && z2 >= -1.0 / 3;
            default:
                if (inside(outline, x1, z1) || inside(outline, x1, z2)
                    || inside(outline, x2, z1) || inside(outline, x2, z2)) return true;
                for (int i = 0; i < outline.length; i++) {
                    double[] a = outline[i], b = outline[(i + 1) % outline.length];
                    if (segment(a, b, x1, z1, x2, z2)) return true;
                }
                return false;
        }
    }

    private static boolean inside(double[][] p, double x, double z) {
        boolean inside = false;
        for (int i = 0, j = p.length - 1; i < p.length; j = i++) {
            if ((p[i][1] > z) != (p[j][1] > z)
                && x < (p[j][0] - p[i][0]) * (z - p[i][1]) / (p[j][1] - p[i][1]) + p[i][0]) inside = !inside;
        }
        return inside;
    }

    private static boolean segment(double[] a, double[] b, double x1, double z1, double x2, double z2) {
        double lo = 0, hi = 1;
        for (int axis = 0; axis < 2; axis++) {
            double min = axis == 0 ? x1 : z1, max = axis == 0 ? x2 : z2;
            double direction = b[axis] - a[axis];
            if (direction == 0) {
                if (a[axis] < min || a[axis] > max) return false;
            } else {
                double t1 = (min - a[axis]) / direction, t2 = (max - a[axis]) / direction;
                lo = Math.max(lo, Math.min(t1, t2));
                hi = Math.min(hi, Math.max(t1, t2));
                if (lo > hi) return false;
            }
        }
        return true;
    }

    private static void order(List<Target> list, Method method, Anchor anchor) {
        int cx = Math.floorDiv(anchor.x, 16), cz = Math.floorDiv(anchor.z, 16);
        Comparator<Target> rows = Comparator.comparingInt(Target::z).thenComparingInt(Target::x);
        Comparator<Target> distance = Comparator.comparingLong(t -> {
            long x = t.x - (long) cx, z = t.z - (long) cz;
            return x * x + z * z;
        });
        Comparator<Target> region = Comparator.comparingInt((Target t) -> Math.floorDiv(t.z, 32))
            .thenComparingInt(t -> Math.floorDiv(t.x, 32));
        Comparator<Target> snake = Comparator.comparingInt(Target::z).thenComparingInt(t -> (t.z & 1) == 0 ? t.x : -t.x);
        switch (method) {
            case REGION -> list.sort(region.thenComparing(rows));
            case LOCALITY -> list.sort(region.thenComparing(snake));
            case CENTER -> list.sort(distance.thenComparing(rows));
            case OUTSIDE_IN -> list.sort(distance.reversed().thenComparing(rows));
            case SPIRAL -> list.sort(Comparator.comparingInt((Target t) -> Math.max(Math.abs(t.x - cx), Math.abs(t.z - cz)))
                .thenComparingDouble(t -> Math.atan2(t.z - cz, t.x - cx)).thenComparing(rows));
            case COLUMNS -> list.sort(Comparator.comparingInt(Target::x).thenComparingInt(Target::z));
            case SNAKE -> list.sort(snake);
            case CHECKERBOARD -> list.sort(Comparator.comparingInt((Target t) -> (t.x + t.z) & 1).thenComparing(rows));
            case RANDOM -> Collections.shuffle(list, new Random(anchor.world.getMostSignificantBits() ^ anchor.world.getLeastSignificantBits() ^ anchor.x ^ anchor.z));
            case ONE_END, ROWS -> list.sort(rows);
            case TWO_ENDS -> {
                list.sort(rows);
                List<Target> sorted = new ArrayList<>(list);
                for (int i = 0; i < list.size(); i++) list.set(i, sorted.get((i & 1) == 0 ? i / 2 : list.size() - 1 - i / 2));
            }
        }
    }

    private WorldGenPlan() {}
}
