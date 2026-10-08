package com.wsteam.wandscape.foundation.util;

import com.wsteam.wandscape.foundation.log.Log;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.level.storage.ValueInput;

/** ValueIO 与现有 NBT 数据载荷之间的边界；解析错误保留路径并向调用方传播。 */
public final class NbtValues {
    private NbtValues() {}

    public static ValueInput input(CompoundTag tag, HolderLookup.Provider registries) {
        return TagValueInput.create(new Reporter(""), registries, tag);
    }

    public static TagValueOutput output(HolderLookup.Provider registries) {
        return TagValueOutput.createWithContext(new Reporter(""), registries);
    }

    private record Reporter(String path) implements ProblemReporter {
        @Override
        public ProblemReporter forChild(PathElement child) {
            return new Reporter(path + child.get());
        }

        @Override
        public void report(Problem problem) {
            Log.warn("NbtValues", "NBT serialization failed at {}: {}", path, problem.description());
            throw new IllegalArgumentException("NBT serialization failed at " + path + ": " + problem.description());
        }
    }
}
