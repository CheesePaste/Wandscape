package com.wsteam.wandscape.content.road;

import com.wsteam.wandscape.content.road.algorithm.RoadRouter;
import com.wsteam.wandscape.content.road.core.*;
import com.wsteam.wandscape.content.road.engine.RoadSavedData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.PathComputationType;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Plans a road-assisted walking route for entities (like Tourists) using the colony road network.
 *
 * <p>Discretizes the high-level {@link TransportRoute} into short, intermediate waypoints
 * so the entity's pathfinder naturally follows roads and stays within local navigation budgets.
 */
public final class RoadWalkPlanner {

    private static final double SAMPLE_INTERVAL = 16.0;

    private RoadWalkPlanner() {}

    /**
     * Plan road-assisted walk waypoints from {@code from} to {@code to}.
     *
     * @param level the level
     * @param from  start position
     * @param to    destination
     * @return intermediate waypoints along the road network, or empty list if no road is beneficial
     */
    public static List<BlockPos> plan(Level level, BlockPos from, BlockPos to) {
        if (level == null || !(level instanceof ServerLevel serverLevel) || from == null || to == null) {
            return Collections.emptyList();
        }

        // Short distance (<= 12 blocks): direct walking is always better than road network routing
        if (from.distSqr(to) <= 144) {
            return Collections.emptyList();
        }

        RoadNetwork network = RoadSavedData.getOrCreate(serverLevel).getNetwork();
        if (network == null || network.isEmpty()) {
            return Collections.emptyList();
        }

        PathPoint startPt = new PathPoint(from.getX(), from.getY(), from.getZ());
        PathPoint endPt = new PathPoint(to.getX(), to.getY(), to.getZ());

        // Walking speeds: onRoad weight = 1, offRoad weight = 2
        TransportRoute route = RoadRouter.plan(network, startPt, endPt, 1, 2);
        if (route == null || route.isEmpty()) {
            return Collections.emptyList();
        }

        // If the route doesn't cruise on any road segment, direct navigation is preferred
        boolean hasOnRoad = route.legs().stream().anyMatch(leg -> !leg.offRoad());
        if (!hasOnRoad) {
            return Collections.emptyList();
        }

        List<BlockPos> waypoints = new ArrayList<>();

        for (SplineLeg leg : route.legs()) {
            double len = leg.getApproxLength();
            int steps = Math.max(1, (int) Math.ceil(len / SAMPLE_INTERVAL));
            double u0 = leg.uStart();
            double u1 = leg.uEnd();

            for (int i = 0; i <= steps; i++) {
                double u = u0 + (u1 - u0) * ((double) i / steps);
                SplineVec3 p = leg.spline().evaluate(u).position();
                int bx = (int) Math.floor(p.x());
                int bz = (int) Math.floor(p.z());

                // Find standing height: for on-road legs keep the spline Y if standable (avoids jumping onto
                // tree canopies or roofs above the road); otherwise use MOTION_BLOCKING_NO_LEAVES.
                int by = resolveWaypointY(level, bx, (int) Math.round(p.y()), bz, !leg.offRoad());
                BlockPos wp = new BlockPos(bx, by, bz);

                if (waypoints.isEmpty()) {
                    waypoints.add(wp);
                } else {
                    BlockPos last = waypoints.get(waypoints.size() - 1);
                    if (last.distSqr(wp) >= 9.0) { // At least 3 blocks apart
                        waypoints.add(wp);
                    }
                }
            }
        }

        // Ensure final target is at the end if beneficial
        if (!waypoints.isEmpty()) {
            BlockPos last = waypoints.get(waypoints.size() - 1);
            if (last.distSqr(to) >= 9.0) {
                waypoints.add(to);
            }
        }

        return waypoints;
    }

    /**
     * Resolve waypoint Y at (x, z): for on-road legs, probe near the spline Y first so
     * roads passing beneath roofs, bridges, or trees do not snap to the overhead structure.
     */
    private static int resolveWaypointY(Level level, int x, int splineY, int z, boolean onRoad) {
        if (onRoad) {
            int top = Math.min(level.getMaxBuildHeight() - 2, splineY + 3);
            int bot = Math.max(level.getMinBuildHeight() + 1, splineY - 3);
            BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos(x, top, z);
            while (mp.getY() >= bot) {
                if (isStandableRoadSpot(level, mp)) {
                    return mp.getY();
                }
                mp.move(0, -1, 0);
            }
        }
        return level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
    }

    private static boolean isStandableRoadSpot(Level level, BlockPos feet) {
        if (!level.getFluidState(feet).isEmpty() || !level.getFluidState(feet.above()).isEmpty()) {
            return false;
        }
        BlockState foot = level.getBlockState(feet);
        boolean footPassable = foot.isAir()
                || (foot.isPathfindable(PathComputationType.LAND)
                        && foot.getCollisionShape(level, feet).max(Direction.Axis.Y) <= 0.5);
        if (!footPassable) return false;
        if (!level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()) {
            return false;
        }
        VoxelShape belowShape = level.getBlockState(feet.below()).getCollisionShape(level, feet.below());
        return !belowShape.isEmpty() && belowShape.max(Direction.Axis.Y) <= 1.0 && level.getFluidState(feet.below()).isEmpty();
    }
}
