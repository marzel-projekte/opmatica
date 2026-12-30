package com.icecheat.opmatica.client.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class ConfigData {

    public SprayCanHandlerConfig sprayCanHandler = new SprayCanHandlerConfig();
    public EasyPlaceMarketConfig easyPlaceMarket = new EasyPlaceMarketConfig();
    public MapartMarketConfig mapartMarket = new MapartMarketConfig();
    public LibraryConfig library = new LibraryConfig();
    public InterfaceConfig userInterface = new InterfaceConfig();
    public UpdateConfig updates = new UpdateConfig();
    public OrdersConfig orders = new OrdersConfig();
    public HudConfig hud = new HudConfig();
    public OnlineConfig online = new OnlineConfig();
    public PlayerModeConfig playerMode = new PlayerModeConfig();
    public TogetherConfig together = new TogetherConfig();
    public BetaConfig beta = new BetaConfig();

    /** The redeemed beta key, see {@link com.icecheat.opmatica.client.beta.BetaKey}. */
    public static class BetaConfig {
        public String key = "";
        /** UUID of the account it belongs to. */
        public String account = "";
        /** When the server last said that it is valid, in milliseconds since 1970. */
        public long confirmed = 0;
    }

    /** Building with others in the same schematic. */
    public static class TogetherConfig {
        public static final String SERVER = "https://opmatica-build-rooms.icecheat.workers.dev";
        public String apiBase = SERVER;
        /** Where the player has been, the last one first. */
        public List<KnownRoom> rooms = new ArrayList<>();
    }

    /** A room to which the player can come back. */
    public static class KnownRoom {
        public String code = "";
        public String title = "";
        /** Name of the player who has opened it, or null when it is unknown. */
        public String owner;
        /** The player has opened it. */
        public boolean owned;
        /** The file of the own schematic that belongs to it, or null. */
        public String file;
        /** In milliseconds since 1970. */
        public long used;
    }

    /** What may happen by itself inside a schematic, see {@link com.icecheat.opmatica.client.living.WorldRules}. */
    public static class PlayerModeConfig {
        public String water = "FLOWS";
        public List<String> rules = new ArrayList<>();
        /** Not one of the rules above, because it is on from the beginning. */
        public boolean damage = true;
        /** How often the state of the schematic is kept while something changes in it. 0 means only when the player wants it. */
        public int historyMinutes = 5;
    }

    /** Which requests the player allows, see {@link com.icecheat.opmatica.client.net.Online}. */
    public static class OnlineConfig {
        public boolean accepted = false;
        public List<String> allowed = new ArrayList<>();
        /** Updates begin switched on, also for players who made their choice before there was a switch for them. */
        public boolean updatesAdded = false;
    }

    /** Material list and progress of the selected schematic while building. */
    public static class HudConfig {
        public boolean materials = true;
        public boolean bar = true;
        /** Light up where the block in the hand belongs. */
        public boolean places = false;
        public String materialsSpot = "TOP_LEFT";
        public String barSpot = "TOP_LEFT";
        public int rows = 8;
        public int scalePercent = 100;
        public int opacityPercent = 85;
        /**
         * What counts for all linked mods, and when the player chose it in milliseconds since 1970. The own values above
         * stay as they are and come back without the other mods. 0 means that nobody has chosen yet.
         */
        public int linkedScalePercent = 0;
        public long scaleChanged = 0;
        public int linkedOpacityPercent = 0;
        public long opacityChanged = 0;
        /** Look like OPPlus and Lyricly when they are installed. */
        public boolean match = true;
        /** Where the player has moved the cards. Without it they are at their spot. */
        public HudPlace materialsPlace;
        public HudPlace barPlace;
    }

    /** Distance of a card from two edges of the screen in GUI pixels. */
    public static class HudPlace {
        public boolean right;
        public boolean bottom;
        public float x;
        public float y;
    }

    public static class OrdersConfig {
        /** Tell the player when somebody takes or finishes one of their build orders. */
        public boolean alerts = true;
        /** Last known state of the player's own unfinished orders: account, then order. */
        public Map<String, Map<String, String>> known = new HashMap<>();
    }

    public static class UpdateConfig {
        /** Look for a new version when the game starts. */
        public boolean check = true;
        /** Install new versions without asking. The older setting "automatic" was off without anybody having chosen it. */
        public boolean install = true;
    }

    public static class LibraryConfig {
        /** Recently used files, relative to the schematics folder. */
        public List<String> recent = new ArrayList<>();
        public String sort = "NEWEST";
    }

    public static class InterfaceConfig {
        public int scalePercent = 100;
        public boolean animations = true;
        public String accent = "ROSE";
        public String startPage = "home";
    }

    public static class MapartMarketConfig {
        public String apiBase = "https://opmatica-mapart-market.icecheat.workers.dev";
    }

    public static class SprayCanHandlerConfig {
        public boolean enabled = true;
        public String sprayMode = "SCHEMATIC";
        public String spraySize = "ONE_BY_ONE";
        public String paintColor = "white";
    }

    public static class EasyPlaceMarketConfig {
        public boolean enabled = true;
        /** Missing in older files, where it followed {@link #enabled}. */
        public Boolean sneakClick;
    }
}
