package com.wsteam.wandscape.content.road.engine;
import com.wsteam.wandscape.content.task.ecs.World;

import com.wsteam.wandscape.content.road.core.*;
import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.*;

/**
 * Persists the road network across world sessions via Minecraft {@link SavedData}.
 *
 * <p>Only edges are persisted. Nodes are rebuilt on load from
 * {@code BuildingSavedData} (building nodes) and intersection detection.
 */
public final class RoadSavedData extends SavedData {

    private static final String TAG = "RoadSavedData";
    private static final String DATA_NAME = "wandscape_roads";

    private final RoadNetwork network;

    private RoadSavedData() {
        this.network = new RoadNetwork();
    }

    // ---- Factory ----

    public static RoadSavedData getOrCreate(ServerLevel level) {
        return level.getDataStorage().computeIfAbsent(
                new SavedDataType<>(
                        net.minecraft.resources.Identifier.fromNamespaceAndPath("wandscape", DATA_NAME),
                        dataLevel -> new RoadSavedData(),
                        dataLevel -> CompoundTag.CODEC.xmap(
                                tag -> load(tag),
                                data -> data.save(new CompoundTag(), java.util.Objects.requireNonNull(dataLevel).registryAccess()))));
    }

    // ---- Accessors ----

    public RoadNetwork getNetwork() { return network; }

    /** Signal that data has changed and needs saving. */
    public void markChanged() {
        setDirty();
    }

    // ---- NBT save ----

    public CompoundTag save(CompoundTag tag,
                            net.minecraft.core.HolderLookup.Provider registries) {
        ListTag edgeList = new ListTag();
        for (RoadEdge edge : network.getEdges().values()) {
            CompoundTag e = new CompoundTag();
            e.store("edgeId", net.minecraft.core.UUIDUtil.CODEC, edge.getEdgeId());
            if (edge.getColonyId() != null) {
                e.store("colonyId", net.minecraft.core.UUIDUtil.CODEC, edge.getColonyId());
            }
            e.store("fromNodeId", net.minecraft.core.UUIDUtil.CODEC, edge.getFromNodeId());
            e.store("toNodeId", net.minecraft.core.UUIDUtil.CODEC, edge.getToNodeId());
            e.putString("tier", edge.getTier());
            e.putString("status", edge.getStatus().name());
            e.putInt("width", edge.getWidth());

            // SplineModel: list of {a: [x,y,z], p: [x,y,z], n: [x,y,z], l: bool}
            ListTag splineTag = new ListTag();
            SplineModel spline = edge.getSpline();
            if (spline != null) {
                for (SplinePoint sp : spline.getPoints()) {
                    CompoundTag spt = new CompoundTag();
                    
                    ListTag aTag = new ListTag();
                    aTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getAnchor().x()));
                    aTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getAnchor().y()));
                    aTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getAnchor().z()));
                    spt.put("a", aTag);
                    
                    ListTag pTag = new ListTag();
                    pTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlPrev().x()));
                    pTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlPrev().y()));
                    pTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlPrev().z()));
                    spt.put("p", pTag);
                    
                    ListTag nTag = new ListTag();
                    nTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlNext().x()));
                    nTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlNext().y()));
                    nTag.add(net.minecraft.nbt.DoubleTag.valueOf(sp.getControlNext().z()));
                    spt.put("n", nTag);
                    
                    spt.putBoolean("l", sp.isLocked());
                    splineTag.add(spt);
                }
            }
            e.put("spline", splineTag);

            // Segment task IDs
            List<Long> taskIds = edge.getSegmentTaskIds();
            long[] arr = new long[taskIds.size()];
            for (int i = 0; i < taskIds.size(); i++) {
                arr[i] = taskIds.get(i);
            }
            e.putLongArray("segmentTaskIds", arr);

            // Per-material demand for this edge's build segment (for refund on withdraw)
            CompoundTag mats = new CompoundTag();
            for (var entry : edge.getMaterialCounts().entrySet()) {
                mats.putInt(entry.getKey(), entry.getValue());
            }
            e.put("materialCounts", mats);

            // 建材自动补料是否已发过（工地缺料不再自动补，改由面板「一键制作」）
            e.putBoolean("autoSupplyDone", edge.isAutoSupplyDone());

            // Placed block positions (for clean demolition)
            ListTag placedTag = new ListTag();
            for (PathPoint bp : edge.getPlacedBlocks()) {
                CompoundTag bpTag = new CompoundTag();
                bpTag.putInt("x", bp.x());
                bpTag.putInt("y", bp.y());
                bpTag.putInt("z", bp.z());
                placedTag.add(bpTag);
            }
            e.put("placedBlocks", placedTag);

            edgeList.add(e);
        }
        tag.put("edges", edgeList);

        Log.info(TAG, "[RoadSavedData] saved edges={}", edgeList.size());
        return tag;
    }

    // ---- NBT load ----

    private static RoadSavedData load(CompoundTag tag) {
        RoadSavedData data = new RoadSavedData();

        ListTag edgeList = tag.getListOrEmpty("edges");
        for (int i = 0; i < edgeList.size(); i++) {
            CompoundTag e = edgeList.getCompoundOrEmpty(i);
            UUID edgeId = e.read("edgeId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            UUID fromNodeId = e.read("fromNodeId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            UUID toNodeId = e.read("toNodeId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow();
            String tier = e.getStringOr("tier", "");

            RoadEdge.EdgeStatus status;
            try {
                status = RoadEdge.EdgeStatus.valueOf(e.getStringOr("status", ""));
            } catch (IllegalArgumentException ex) {
                status = RoadEdge.EdgeStatus.PLANNED;
            }

            // SplineModel
            SplineModel model = new SplineModel();
            if (e.getList("spline").isPresent()) {
                ListTag splineTag = e.getListOrEmpty("spline");
                for (int j = 0; j < splineTag.size(); j++) {
                    CompoundTag spt = splineTag.getCompoundOrEmpty(j);
                    ListTag aTag = spt.getListOrEmpty("a");
                    ListTag pTag = spt.getListOrEmpty("p");
                    ListTag nTag = spt.getListOrEmpty("n");
                    boolean locked = spt.getBooleanOr("l", false);
                    
                    SplineVec3 a = new SplineVec3(aTag.getDoubleOr(0, 0.0D), aTag.getDoubleOr(1, 0.0D), aTag.getDoubleOr(2, 0.0D));
                    SplineVec3 p = new SplineVec3(pTag.getDoubleOr(0, 0.0D), pTag.getDoubleOr(1, 0.0D), pTag.getDoubleOr(2, 0.0D));
                    SplineVec3 n = new SplineVec3(nTag.getDoubleOr(0, 0.0D), nTag.getDoubleOr(1, 0.0D), nTag.getDoubleOr(2, 0.0D));
                    
                    model.getPoints().add(new SplinePoint(a, p, n, locked));
                }
            } else if (e.getList("path").isPresent()) {
                // Fallback for legacy worlds (convert PathPoints to a linear spline)
                ListTag pathTag = e.getListOrEmpty("path");
                for (int j = 0; j < pathTag.size(); j++) {
                    CompoundTag pt = pathTag.getCompoundOrEmpty(j);
                    double px = pt.getIntOr("x", 0) + 0.5;
                    double py = pt.getIntOr("y", 0);
                    double pz = pt.getIntOr("z", 0) + 0.5;
                    SplineVec3 v = new SplineVec3(px, py, pz);
                    model.getPoints().add(new SplinePoint(v, v, v, true));
                }
            }

            // Segment task IDs
            long[] taskIdArr = e.getLongArray("segmentTaskIds").orElseGet(() -> new long[0]);
            List<Long> taskIds = new ArrayList<>();
            for (long tid : taskIdArr) {
                taskIds.add(tid);
            }

            UUID colonyId = e.read("colonyId", net.minecraft.core.UUIDUtil.CODEC).isPresent() ? e.read("colonyId", net.minecraft.core.UUIDUtil.CODEC).orElseThrow() : null;
            RoadEdge edge = new RoadEdge(edgeId, colonyId, fromNodeId, toNodeId,
                    tier, model, taskIds, status);

            if (e.contains("width")) {
                edge.setWidth(e.getIntOr("width", 0));
            }

            // Placed block positions (for clean demolition)
            if (e.contains("placedBlocks")) {
                List<PathPoint> placed = new ArrayList<>();
                ListTag placedTag = e.getListOrEmpty("placedBlocks");
                for (int j = 0; j < placedTag.size(); j++) {
                    CompoundTag bpTag = placedTag.getCompoundOrEmpty(j);
                    placed.add(new PathPoint(
                            bpTag.getIntOr("x", 0), bpTag.getIntOr("y", 0), bpTag.getIntOr("z", 0)));
                }
                edge.setPlacedBlocks(placed);
            }

            // Per-material demand (for refund on withdraw)
            if (e.getCompound("materialCounts").isPresent()) {
                CompoundTag mats = e.getCompoundOrEmpty("materialCounts");
                Map<String, Integer> m = new LinkedHashMap<>();
                for (String k : mats.keySet()) {
                    m.put(k, mats.getIntOr(k, 0));
                }
                edge.setMaterialCounts(m);
            }

            // 旧档没有这一位 → 视为没自动补过料：缺料时还能自动补一次。
            edge.setAutoSupplyDone(e.getBooleanOr("autoSupplyDone", false));

            data.network.addEdge(edge);
        }

        Log.info(TAG, "[RoadSavedData] loaded edges={}", edgeList.size());
        return data;
    }
}
