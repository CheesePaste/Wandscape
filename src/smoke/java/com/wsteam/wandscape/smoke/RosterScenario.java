package com.wsteam.wandscape.smoke;

import com.mojang.authlib.GameProfile;
import com.wsteam.wandscape.api.ColonyApi;
import com.wsteam.wandscape.api.WandscapeApis;
import com.wsteam.wandscape.content.colony.network.ColonyMemberActionPacket;
import com.wsteam.wandscape.content.colony.network.ColonySettingUpdatePacket;
import com.wsteam.wandscape.content.colony.roster.ColonyRole;
import io.netty.buffer.Unpooled;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.common.util.FakePlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * B4 花名册场景：payload 线格式 round-trip + 越权负例，全部走真实生产路径。
 *
 * <ul>
 *   <li>round-trip：{@link ColonyMemberActionPacket#STREAM_CODEC} 对全部 7 种动作 ×
 *       各档位（含 null）编码→解码等值；{@link ColonySettingUpdatePacket} 同理。</li>
 *   <li>越权负例：经 {@link ColonyMemberActionPacket#handleServer} 真实 handler
 *       （server.execute 延迟到下一 tick 生效），非成员调档、非成员邀请、无邀请自称接受、
 *       OWNER 直设 OWNER、MEMBER 越权调档、null 档位——花名册一律保持权威值；
 *       正向对照（OWNER 经包设 MANAGER 成功）证明各拒止并非空转。</li>
 *   <li>玩家身份用 {@link FakePlayer}：判权只读 (colonyId, UUID) 花名册，与连接无关。</li>
 * </ul>
 */
public final class RosterScenario {

    /** Records one assertion; implemented by SmokeServer.check. */
    public interface AssertionSink {
        void check(String name, boolean passed, Object actual);
    }

    private final AssertionSink sink;

    private UUID colonyId;
    private ServerPlayer owner;
    private ServerPlayer outsider;
    private ServerPlayer member;
    private int step = -1;

    public RosterScenario(AssertionSink sink) {
        this.sink = sink;
    }

    private void check(String name, boolean passed, Object actual) {
        sink.check(name, passed, actual);
    }

    /** @return true when the scenario has finished. */
    public boolean tick(MinecraftServer server, int ticks, Map<String, Object> observed) {
        if (step < 0) setup(server, observed);
        // 每步：上一 tick 发出的包经 server.execute 已在本 tick 生效，先断言再发下一包。
        switch (step) {
            case 0 -> { assertDeniedBaseline(); fireOutsiderSetRole(); }
            case 1 -> { assertOutsiderSetRoleDenied(); fireOutsiderInvite(); }
            case 2 -> { assertOutsiderInviteDenied(); fireOutsiderAccept(); }
            case 3 -> { assertOutsiderAcceptDenied(); fireOwnerSetOwner(); }
            case 4 -> { assertOwnerSetOwnerDenied(); fireMemberSetRole(); }
            case 5 -> { assertMemberSetRoleDenied(); fireNullRole(); }
            case 6 -> { assertNullRoleDenied(); fireOwnerPositive(); }
            case 7 -> { assertOwnerPositiveApplied(); return true; }
            default -> { return true; }
        }
        step++;
        return false;
    }

    // ── 夹具：真实 ColonyApi + 花名册（UUID 层，与在线状态无关） ──────────────

    private void setup(MinecraftServer server, Map<String, Object> observed) {
        step = 0;
        var level = server.overworld();
        level.getChunkAt(new BlockPos(3, -60, 3));
        ColonyApi api = WandscapeApis.getColonyApi();
        UUID uuidA = UUID.nameUUIDFromBytes(("roster/" + server.getPort() + "/owner").getBytes());
        UUID uuidB = UUID.nameUUIDFromBytes(("roster/" + server.getPort() + "/outsider").getBytes());
        UUID uuidX = UUID.nameUUIDFromBytes(("roster/" + server.getPort() + "/member").getBytes());
        colonyId = api.createColony(new BlockPos(3, -60, 3), uuidA);
        check("colony created with founder recorded", colonyId != null && uuidA.equals(api.getFounder(colonyId)), String.valueOf(api.getFounder(colonyId)));
        check("founder installed as sole OWNER by createColony", api.getRole(colonyId, uuidA) == ColonyRole.OWNER, String.valueOf(api.getRole(colonyId, uuidA)));
        check("api setRole grants MEMBER fixture", api.setRole(colonyId, uuidX, ColonyRole.MEMBER) && api.getRole(colonyId, uuidX) == ColonyRole.MEMBER, String.valueOf(api.getRole(colonyId, uuidX)));
        check("outsider starts off roster", api.getRole(colonyId, uuidB) == null, String.valueOf(api.getRole(colonyId, uuidB)));

        owner = new FakePlayer(level, new GameProfile(uuidA, "SmokeOwner"));
        outsider = new FakePlayer(level, new GameProfile(uuidB, "SmokeOutsider"));
        member = new FakePlayer(level, new GameProfile(uuidX, "SmokeMember"));
        observed.put("rosterColonyId", String.valueOf(colonyId));
        observed.put("rosterRoles", Map.of("owner", String.valueOf(api.getRole(colonyId, uuidA)), "member", String.valueOf(api.getRole(colonyId, uuidX))));

        roundTripMemberActions(server);
        roundTripSettingUpdate(server);
    }

    // ── round-trip：全动作 × 档位（含 null）编码→解码等值 ────────────────────

    private void roundTripMemberActions(MinecraftServer server) {
        for (ColonyMemberActionPacket.Action action : ColonyMemberActionPacket.Action.values()) {
            List<String> mismatch = new ArrayList<>();
            for (ColonyRole role : new ColonyRole[]{null, ColonyRole.ALLY, ColonyRole.MEMBER, ColonyRole.MANAGER, ColonyRole.OWNER}) {
                roundTrip(server, new ColonyMemberActionPacket(action, colonyId, member.getUUID(), role), mismatch);
            }
            roundTrip(server, new ColonyMemberActionPacket(action, null, null, null), mismatch);
            check("member action codec round-trip " + action, mismatch.isEmpty(), mismatch);
        }
    }

    private void roundTripSettingUpdate(MinecraftServer server) {
        List<String> mismatch = new ArrayList<>();
        roundTrip(server, new ColonySettingUpdatePacket("colony.name", "Smoke Town"), mismatch);
        roundTrip(server, new ColonySettingUpdatePacket("tourist_spawning", "false"), mismatch);
        check("setting update codec round-trip", mismatch.isEmpty(), mismatch);
    }

    private void roundTrip(MinecraftServer server, Object payload, List<String> mismatch) {
        try {
            var buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), server.registryAccess());
            if (payload instanceof ColonyMemberActionPacket pkt) {
                ColonyMemberActionPacket.STREAM_CODEC.encode(buf, pkt);
                ColonyMemberActionPacket back = ColonyMemberActionPacket.STREAM_CODEC.decode(buf);
                if (!pkt.equals(back)) mismatch.add(pkt.toString() + " -> " + back);
            } else if (payload instanceof ColonySettingUpdatePacket pkt) {
                ColonySettingUpdatePacket.STREAM_CODEC.encode(buf, pkt);
                ColonySettingUpdatePacket back = ColonySettingUpdatePacket.STREAM_CODEC.decode(buf);
                if (!pkt.equals(back)) mismatch.add(pkt.toString() + " -> " + back);
            }
        } catch (Throwable t) {
            mismatch.add(payload + " threw " + t);
        }
    }

    // ── 越权负例：每步先发包，下一 tick 断言花名册保持权威值 ──────────────────

    private ColonyApi api() { return WandscapeApis.getColonyApi(); }

    private void fireOutsiderSetRole() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.SET_ROLE, colonyId, member.getUUID(), ColonyRole.MANAGER), outsider);
    }

    private void assertDeniedBaseline() { /* 步骤 0 只发不收：断言在步骤 1 */ }

    private void assertOutsiderSetRoleDenied() {
        check("outsider SET_ROLE denied", api().getRole(colonyId, member.getUUID()) == ColonyRole.MEMBER, api().getRole(colonyId, member.getUUID()));
    }

    private void fireOutsiderInvite() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.INVITE, colonyId, outsider.getUUID(), ColonyRole.ALLY), outsider);
    }

    private void assertOutsiderInviteDenied() {
        check("outsider INVITE denied (target roster unchanged)", api().getRole(colonyId, outsider.getUUID()) == null, api().getRole(colonyId, outsider.getUUID()));
    }

    private void fireOutsiderAccept() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.ACCEPT, colonyId, null, ColonyRole.OWNER), outsider);
    }

    private void assertOutsiderAcceptDenied() {
        check("forged ACCEPT without invite denied", api().getRole(colonyId, outsider.getUUID()) == null, api().getRole(colonyId, outsider.getUUID()));
    }

    private void fireOwnerSetOwner() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.SET_ROLE, colonyId, member.getUUID(), ColonyRole.OWNER), owner);
    }

    private void assertOwnerSetOwnerDenied() {
        check("SET_ROLE to OWNER rejected (transfer is the only path)", api().getRole(colonyId, member.getUUID()) == ColonyRole.MEMBER, api().getRole(colonyId, member.getUUID()));
    }

    private void fireMemberSetRole() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.SET_ROLE, colonyId, outsider.getUUID(), ColonyRole.ALLY), member);
    }

    private void assertMemberSetRoleDenied() {
        check("MEMBER elevation attempt denied", api().getRole(colonyId, outsider.getUUID()) == null, api().getRole(colonyId, outsider.getUUID()));
    }

    private void fireNullRole() {
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.SET_ROLE, colonyId, member.getUUID(), null), owner);
    }

    private void assertNullRoleDenied() {
        check("null role rejected", api().getRole(colonyId, member.getUUID()) == ColonyRole.MEMBER, api().getRole(colonyId, member.getUUID()));
    }

    private void fireOwnerPositive() {
        // SET_ROLE 只调整在册成员（新成员入册走 INVITE+ACCEPT）；正向对照取在册的 MEMBER 升 MANAGER。
        ColonyMemberActionPacket.handleServer(new ColonyMemberActionPacket(
                ColonyMemberActionPacket.Action.SET_ROLE, colonyId, member.getUUID(), ColonyRole.MANAGER), owner);
    }

    private void assertOwnerPositiveApplied() {
        check("OWNER SET_ROLE applies (positive control)", api().getRole(colonyId, member.getUUID()) == ColonyRole.MANAGER, api().getRole(colonyId, member.getUUID()));
    }
}
