package net.dungeonrealms.map;

import java.util.Map;

/** Connects bundled named elite pins with their in-game Monster Journal levels. */
final class AtlasEliteLevels {
    private static final Map<String, Integer> LEVELS = Map.ofEntries(
            Map.entry("mainland.elite.old-wheat-farmer", 13),
            Map.entry("mainland.elite.old-carrot-farmer", 12),
            Map.entry("mainland.elite.adra-the-shrine-guardian", 15),
            Map.entry("mainland.elite.mitsuki-the-dominator", 17),
            Map.entry("mainland.elite.shog-the-overseer", 36),
            Map.entry("mainland.elite.captain-redbeard", 34),
            Map.entry("mainland.elite.raelynn-the-crimson-sorceress", 28),
            Map.entry("mainland.elite.the-nest-queen", 36),
            Map.entry("mainland.elite.merida-the-huntress", 36),
            Map.entry("mainland.elite.cop-jak", 38),
            Map.entry("mainland.elite.taylor-the-helmchen-lord", 38),
            Map.entry("mainland.elite.ragnar-the-commander", 48),
            Map.entry("mainland.elite.pyro-the-crazed-bandit", 50),
            Map.entry("mainland.elite.yakhel-the-ravager", 50),
            Map.entry("mainland.elite.the-king-of-greed", 52),
            Map.entry("mainland.elite.zion-the-skeleton-king", 57),
            Map.entry("mainland.elite.siora-the-shaman", 58),
            Map.entry("mainland.elite.redeye-the-exiled-bandit", 58),
            Map.entry("mainland.elite.azemar-the-great-knight", 58),
            Map.entry("mainland.elite.collector-of-treasure", 70),
            Map.entry("mainland.elite.sylasia-the-mender", 72),
            Map.entry("mainland.elite.larith-the-guardian", 74),
            Map.entry("mainland.elite.zephyr-the-grand-wizard", 72),
            Map.entry("mainland.elite.drak-thul-the-scourge", 70),
            Map.entry("mainland.elite.mother-of-doom", 78),
            Map.entry("mainland.elite.blayshan-the-naga", 78),
            Map.entry("mainland.elite.the-forgotten-librarian", 87),
            Map.entry("mainland.elite.the-dark-one", 88),
            Map.entry("mainland.elite.valkir-the-storm-caller", 88),
            Map.entry("mainland.elite.the-blood-butcher", 95),
            Map.entry("mainland.elite.skarr-the-conqueror", 92),
            Map.entry("mainland.elite.krell-the-general", 95),
            Map.entry("mainland.elite.priscilla-the-ice-queen", 96),
            Map.entry("mainland.elite.xul-grath-the-champion", 105),
            Map.entry("avalon.elite.impa-the-impaler", 70),
            Map.entry("avalon.elite.duranor-the-enslaver", 76),
            Map.entry("avalon.elite.arethusa-the-empress", 90),
            Map.entry("avalon.elite.ben-the-undead-chef", 93),
            Map.entry("avalon.elite.kilatan-the-daemon-lord", 100));

    private AtlasEliteLevels() {}

    static Integer level(MapPack.Layer layer, MapPack.Point point) {
        if (layer == null || point == null || !MapPack.BUNDLED_ID.equals(layer.packId())
                || !"elite".equals(point.category())) {
            return null;
        }
        return LEVELS.get(point.id());
    }
}
