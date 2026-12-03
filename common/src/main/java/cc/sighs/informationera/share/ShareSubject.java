package cc.sighs.informationera.share;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * ACL 的授权主体：所有人、某个玩家（离线也按 UUID 生效）或原版记分板队伍。
 *
 * <p>身份不使用玩家名或显示名。队伍名只能来自原版 scoreboard，匹配时由调用方每次
 * 从服务端实时读取，不能把成员列表缓存进规则。
 */
public final class ShareSubject {

    public enum Kind {
        ALL,
        PLAYER,
        TEAM
    }

    public static final ShareSubject ALL = new ShareSubject(Kind.ALL, null, "");

    private static final int MAX_TEAM_LENGTH = 64;

    private final Kind kind;
    private final UUID playerId;
    private final String teamName;

    private ShareSubject(Kind kind, UUID playerId, String teamName) {
        this.kind = kind;
        this.playerId = playerId;
        this.teamName = teamName == null ? "" : teamName;
    }

    public static ShareSubject player(UUID id) {
        if (id == null) {
            throw new IllegalArgumentException("player id is required");
        }
        return new ShareSubject(Kind.PLAYER, id, "");
    }

    public static ShareSubject team(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty() || clean.length() > MAX_TEAM_LENGTH) {
            throw new IllegalArgumentException("invalid team name");
        }
        return new ShareSubject(Kind.TEAM, null, clean);
    }

    public Kind kind() {
        return kind;
    }

    public UUID playerId() {
        return playerId;
    }

    public String teamName() {
        return teamName;
    }

    public boolean isAll() {
        return kind == Kind.ALL;
    }

    /**
     * 主体是否命中当前查看者。
     *
     * @param viewer 查看者 UUID；匿名查看者可为 null，此时只有 ALL 命中
     * @param teams  查看者当前所在的 scoreboard 队伍名（大小写原样）
     */
    public boolean matches(UUID viewer, Set<String> teams) {
        return switch (kind) {
            case ALL -> true;
            case PLAYER -> viewer != null && viewer.equals(playerId);
            case TEAM -> teams != null && teams.contains(teamName);
        };
    }

    /** 线上格式：{@code *}、{@code p:<uuid>}、{@code t:<team>}。 */
    public String wire() {
        return switch (kind) {
            case ALL -> "*";
            case PLAYER -> "p:" + playerId;
            case TEAM -> "t:" + teamName;
        };
    }

    /** 解析失败返回 null，整条规则应被丢弃，不能退化成 ALL。 */
    public static ShareSubject parse(String raw) {
        if (raw == null) {
            return null;
        }
        String value = raw.trim();
        if ("*".equals(value) || "all".equals(value.toLowerCase(Locale.ROOT))) {
            return ALL;
        }
        if (value.startsWith("p:")) {
            try {
                return player(UUID.fromString(value.substring(2)));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        if (value.startsWith("t:")) {
            try {
                return team(value.substring(2));
            } catch (IllegalArgumentException invalid) {
                return null;
            }
        }
        return null;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof ShareSubject subject)) {
            return false;
        }
        return kind == subject.kind && Objects.equals(playerId, subject.playerId)
                && teamName.equals(subject.teamName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(kind, playerId, teamName);
    }

    @Override
    public String toString() {
        return wire();
    }
}
