package com.clogman;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.annotations.SerializedName;
import com.google.inject.Provides;
import lombok.Getter;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.events.*;
import net.runelite.api.widgets.ComponentID;
import net.runelite.api.widgets.InterfaceID;
import net.runelite.api.widgets.Widget;
import net.runelite.api.gameval.VarClientID;
import net.runelite.api.gameval.VarPlayerID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.chat.ChatColorType;
import net.runelite.client.chat.ChatMessageBuilder;
import net.runelite.client.chat.ChatMessageManager;
import net.runelite.client.chat.QueuedMessage;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.ConfigChanged;
import net.runelite.client.game.ItemManager;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.game.chatbox.ChatboxItemSearch;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ColorUtil;
import net.runelite.client.util.Filepath;
import net.runelite.client.util.ImageUtil;
import net.runelite.client.util.Text;
import okhttp3.OkHttpClient;

import javax.inject.Inject;
import java.awt.image.BufferedImage;
import java.awt.Color;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Slf4j
@PluginDescriptor(
    name = "Clogman Mode",
    // Names the plugin's data directory, where downloaded restriction data is kept
    internalName = "clogman-mode",
    description = "Restricts item usage based on collection log unlocks and item dependencies",
    tags = {"collection", "log", "clog", "bronzeman", "restriction", "ironman"}
)
public class ClogmanPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "clogman";
    private static final String UNLOCKED_ITEMS_KEY = "unlockedItems";
    private static final String MANUALLY_ADDED_KEY = "manuallyAdded";
    private static final String MANUALLY_REMOVED_KEY = "manuallyRemoved";
    private static final String KEEP_UP_TO_DATE_KEY = "keepUpToDate";

    // Fired once per obtained item, for the whole log, the tick after the collection log opens
    private static final int COLLECTION_LOG_ITEM_SCRIPT = 4100;

    // Fired once the collection log interface has finished constructing
    private static final int COLLECTION_LOG_SETUP_SCRIPT = 7797;

    // Resets the collection log's tab view - closes the Search toggle back out after it's served
    // its purpose of making the client report every item
    private static final int COLLECTION_LOG_INIT_SCRIPT = 2240;

    // Player-owned house adventure log interfaces; a collection log opened from one may be another player's
    private static final int ADVENTURE_LOG_GROUP = 187;
    private static final int ADVENTURE_LOG_NEW_GROUP = 947;

    // World types with their own collection log for the same character; never sync from these
    private static final EnumSet<WorldType> NON_STANDARD_WORLDS = EnumSet.of(
        WorldType.SEASONAL, WorldType.DEADMAN, WorldType.BETA_WORLD, WorldType.NOSAVE_MODE,
        WorldType.TOURNAMENT_WORLD, WorldType.QUEST_SPEEDRUNNING, WorldType.PVP_ARENA);

    // Region ID for the Grand Exchange, used to scope GE search restriction to the GE itself
    // (the same search widget is reused elsewhere, e.g. sailing's mermaid riddle item search)
    private static final int GE_REGION_ID = 12598;

    // Actions that gain value from an item, blocked for locked items. Actions that take resources
    // back out of an item (empty, uncharge, dismantle, revert, detach) are never blocked, so a data
    // update or a manual lock can't trap a player's materials inside one.
    private static final Set<String> RESTRICTED_ACTIONS = Set.of(
        "wear", "wield", "equip", "eat", "drink", "use",
        "read", "open", "rub", "break", "activate", "commune",
        "fill", "operate", "invigorate", "charge", "teleport", "attach"
    );

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    @Getter
    private ClogmanConfig config;

    @Inject
    private ConfigManager configManager;

    @Inject
    private ChatMessageManager chatMessageManager;

    @Inject
    private ItemManager itemManager;

    @Inject
    private OverlayManager overlayManager;

    @Inject
    private ClientToolbar clientToolbar;

    @Inject
    private ChatboxItemSearch chatboxItemSearch;

    @Inject
    private Gson gson;

    @Inject
    private OkHttpClient okHttpClient;

    @Inject
    private ClogmanOverlay overlay;

    @Inject
    private ClogmanUnlockPopupOverlay popupOverlay;

    @Inject
    private PrayerOverlay prayerOverlay;

    @Inject
    private WorldObjectOverlay worldObjectOverlay;

    // Set to null on shutdown while client thread tasks may still be queued, so read it once
    private volatile ClogmanPanel panel;
    private NavigationButton navButton;

    // Restriction data loaded from JSON, plus any collection log slots the game has that it
    // doesn't and the item sets with a restricted piece. Replaced, never changed, so the side
    // panel can read it off the client thread.
    private volatile ClogIndex clogIndex = ClogIndex.EMPTY;

    // Whether the game's own collection log, and its item sets, have been read since the data was
    // loaded
    private boolean liveSlotsRead = false;
    private boolean liveItemSetsRead = false;

    // The restriction data in use, before the game's own collection log is added to it, and any
    // data waiting for the player to log out. Null if the bundled data could not be read.
    private volatile DataSwitch dataSwitch;

    // Null if there is no place to keep downloaded data
    private volatile DataDownloader downloader;
    private volatile RestrictionData bundledData;

    // Saved unlocks of the current player. Only the IDs in the current data are in the sets
    // below; the others are kept aside and saved again, so an older data file loses nothing.
    private final SavedItems savedUnlocked = new SavedItems();
    private final SavedItems savedManuallyAdded = new SavedItems();
    private final SavedItems savedManuallyRemoved = new SavedItems();

    // Set of unlocked collection log item IDs for the current player
    private final Set<Integer> unlockedClogItems = savedUnlocked.known;

    // Track manually added unlocks (user added via panel, not from clog scan)
    @Getter
    private final Set<Integer> manuallyAdded = savedManuallyAdded.known;

    // Track manually removed/locked items (user locked via panel despite being in clog)
    @Getter
    private final Set<Integer> manuallyRemoved = savedManuallyRemoved.known;

    // Items that are currently available (unlocked or dependencies met). Replaced as a whole,
    // never changed in place, as the overlay and side panel read it while it is recalculated.
    private volatile Set<Integer> availableItems = Collections.emptySet();

    // Whether the current player's unlocks have been loaded. Equipped-item warnings wait for it, as
    // everything looks locked until then
    private boolean unlocksLoaded = false;

    // Locked items the player has been told they are wearing this session
    private final EquippedWarnings equippedWarnings = new EquippedWarnings();

    // Restricted prayers the player has been told are on this session, and whether they have been
    // told they carry a locked Horn of Bran
    private final Set<PrayerRestriction> warnedPrayers = EnumSet.noneOf(PrayerRestriction.class);
    private boolean warnedCarryingHorn = false;

    // Whether the player has been told this session that the game announces new collection log
    // items neither in chat nor in a popup
    private boolean warnedNotificationsOff = false;
    // Text of the native popup last read for a collection log unlock, so each popup is read once
    // although NOTIFICATION_START reruns throughout its open animation
    private String lastNotificationTitle;
    private String lastNotificationMain;

    // Objects that are or can turn into a POH fixture, by WorldView ID, kept up to date by the
    // spawn events so the overlay never searches the scene. Concurrent, as shutDown clears it on
    // the Swing thread while the client thread may still be drawing or filling it.
    private final Map<Integer, Set<TileObject>> trackedObjects = new ConcurrentHashMap<>();

    // Locked passive parts of the player's own boat they have been told about this session
    private final Set<SailingFacility> warnedBoatParts = EnumSet.noneOf(SailingFacility.class);

    // Track collection log interface state
    private boolean collectionLogOpen = false;
    private boolean adventureLogOpen = false;

    // Collection log was opened from an adventure log, so it may belong to another player: never sync it
    private boolean collectionLogReadOnly = false;

    // Obtained item ids reported by the collection log since the last sync, and the tick the last one arrived
    private final Set<Integer> pendingClogSync = new HashSet<>();
    private int lastClogItemTick = -1;
    // Whether COLLECTION_LOG_ITEM_SCRIPT has fired at all since the log was last opened - tells a
    // burst that reported nothing apart from one that never started
    private boolean clogItemScriptSeenThisOpen = false;
    // Whether the Search toggle has already been triggered for the current open - it re-fires
    // COLLECTION_LOG_SETUP_SCRIPT itself, so this stops that becoming an infinite loop
    private boolean collectionLogSearchTriggeredThisOpen = false;

    // Chat icon offset in the modIcons array (-1 means not loaded yet)
    private int chatIconOffset = -1;

    // Track when player is actually logging in (not just scene loading)
    private boolean loggingIn = false;

    @Override
    protected void startUp() throws Exception
    {
        migrateUnlockExceptions();
        loadRestrictionData();
        overlayManager.add(overlay);
        overlayManager.add(popupOverlay);
        overlayManager.add(prayerOverlay);
        overlayManager.add(worldObjectOverlay);

        // Create and register the side panel
        panel = new ClogmanPanel(this, itemManager, client, clientThread, chatboxItemSearch);

        // Load the sidebar icon
        BufferedImage icon = ImageUtil.loadImageResource(getClass(), "/clogman-icon.png");

        navButton = NavigationButton.builder()
            .tooltip("Clogman Mode")
            .icon(icon)
            .priority(6)
            .panel(panel)
            .build();

        clientToolbar.addNavigation(navButton);

        checkForNewerData();

        if (client.getGameState() == GameState.LOGGED_IN)
        {
            clientThread.invoke(() ->
            {
                // May run after the plugin has been turned off again
                ClogmanPanel currentPanel = panel;
                if (currentPanel != null)
                {
                    // The scene's spawn events have already fired
                    trackLoadedObjects();
                    addLiveLogItems();
                    loadUnlockedItems();
                    recalculateAvailableItems();
                    warnAboutEquippedItems();
                    warnAboutPrayers();
                    warnAboutCarryingHorn();
                    warnIfNotificationsOff();
                    currentPanel.refresh();
                }
            });
        }
    }

    @Override
    protected void shutDown() throws Exception
    {
        overlayManager.remove(overlay);
        overlayManager.remove(popupOverlay);
        overlayManager.remove(prayerOverlay);
        overlayManager.remove(worldObjectOverlay);
        popupOverlay.clear();
        clientToolbar.removeNavigation(navButton);
        DataDownloader source = downloader;
        if (source != null)
        {
            source.cancel();
            downloader = null;
        }
        forgetPlayer();
        // Stops a queued startUp task from tracking the scene again before this clears it
        panel = null;
        trackedObjects.clear();
        navButton = null;
        chatIconOffset = -1;
    }

    @Provides
    ClogmanConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(ClogmanConfig.class);
    }

    private void migrateUnlockExceptions()
    {
        boolean migrated = UnlockExceptionsMigration.migrate(new UnlockExceptionsMigration.Store()
        {
            @Override
            public String get(String key)
            {
                return configManager.getConfiguration(CONFIG_GROUP, key);
            }

            @Override
            public void set(String key, String value)
            {
                configManager.setConfiguration(CONFIG_GROUP, key, value);
            }

            @Override
            public void unset(String key)
            {
                configManager.unsetConfiguration(CONFIG_GROUP, key);
            }
        });
        if (migrated)
        {
            log.info("Migrated the old unlock rules to Unlock Exceptions");
        }
    }

    private void loadRestrictionData()
    {
        downloader = null;
        dataSwitch = null;

        bundledData = readBundledData();
        if (bundledData == null)
        {
            return;
        }

        try
        {
            downloader = new DataDownloader(okHttpClient, gson, DataDownloader.URL, new DataFile(getPluginDirectory()), bundledData);
        }
        catch (IOException | RuntimeException e)
        {
            log.warn("No place to keep downloaded restriction data, using the bundled data only", e);
        }
        RestrictionData best = bestLocalData(downloader);
        dataSwitch = new DataSwitch(best);
        useData(best);
    }

    private RestrictionData readBundledData()
    {
        try (InputStream is = getClass().getResourceAsStream("/clog_restrictions.json"))
        {
            if (is == null)
            {
                log.error("Could not find clog_restrictions.json in resources");
                return null;
            }
            return RestrictionData.parse(gson, new InputStreamReader(is, StandardCharsets.UTF_8));
        }
        catch (Exception e)
        {
            log.error("Failed to load restriction data", e);
            return null;
        }
    }

    /**
     * The newest usable data kept from a download if Keep Data Up To Date is on, otherwise the
     * bundled data. Reads the disk, so best kept off the client thread.
     */
    private RestrictionData bestLocalData(DataDownloader source)
    {
        return config.keepUpToDate() && source != null ? source.loadBest() : bundledData;
    }

    /**
     * Starts using other data. The game's own collection log and item sets are read again for it
     * on the next login.
     */
    private void useData(RestrictionData newData)
    {
        clogIndex = new ClogIndex(newData.collectionLogItems, newData.derivedItems);
        liveSlotsRead = false;
        liveItemSetsRead = false;
        log.info("Using restriction data revision {} ({}): {} collection log items, {} derived items",
            newData.revision, newData.generated, newData.collectionLogItems.size(), newData.derivedItems.size());
    }

    /**
     * Downloads newer data if Keep Data Up To Date is on and it is time to. Data that comes is used
     * once logged out.
     */
    private void checkForNewerData()
    {
        DataDownloader source = downloader;
        DataSwitch target = dataSwitch;
        if (!config.keepUpToDate() || source == null || target == null)
        {
            return;
        }

        source.check(Instant.now(), target.inUse(), newer -> clientThread.invoke(() ->
        {
            // The plugin, or the option, may have been turned off since
            if (source == downloader && config.keepUpToDate() && target.offerNewer(newer))
            {
                usePendingData();
            }
        }));
    }

    /**
     * Starts using the data waiting in dataSwitch, unless the player is in the game. Must be called
     * on the client thread.
     */
    private void usePendingData()
    {
        DataSwitch target = dataSwitch;
        RestrictionData applied = target != null ? target.apply(isLoggedOut(client.getGameState())) : null;
        if (applied != null)
        {
            useData(applied);
            refreshPanel();
        }
    }

    static boolean isLoggedOut(GameState state)
    {
        return state == GameState.UNKNOWN || state == GameState.STARTING
            || state == GameState.LOGIN_SCREEN || state == GameState.LOGIN_SCREEN_AUTHENTICATOR;
    }

    /**
     * Keep Data Up To Date was toggled: switch to the kept or the bundled data once logged out, and
     * check for newer data if it is on. Saved unlocks are untouched, as IDs the data in use doesn't
     * know are kept aside.
     */
    private void onKeepUpToDateChanged()
    {
        DataDownloader source = downloader;
        DataSwitch target = dataSwitch;
        if (source == null || target == null)
        {
            return;
        }

        source.cancel();
        // Read here, off the client thread
        RestrictionData best = bestLocalData(source);
        clientThread.invoke(() ->
        {
            if (source == downloader)
            {
                target.switchTo(best);
                usePendingData();
                checkForNewerData();
            }
        });
    }

    /**
     * Loads the clogman chat icon into the client's mod icons array.
     * This allows using <img=X> tags in chat/widget text.
     */
    private void loadChatIcon()
    {
        final IndexedSprite[] modIcons = client.getModIcons();

        // Already loaded or not ready
        if (chatIconOffset != -1 || modIcons == null)
        {
            return;
        }

        BufferedImage image = ImageUtil.loadImageResource(getClass(), "/clogman-chat-icon.png");
        if (image == null)
        {
            log.warn("Could not load clogman chat icon");
            return;
        }

        IndexedSprite indexedSprite = ImageUtil.getImageIndexedSprite(image, client);
        if (indexedSprite == null)
        {
            log.warn("Could not convert chat icon to IndexedSprite");
            return;
        }

        chatIconOffset = modIcons.length;

        final IndexedSprite[] newModIcons = Arrays.copyOf(modIcons, modIcons.length + 1);
        newModIcons[newModIcons.length - 1] = indexedSprite;
        client.setModIcons(newModIcons);

        log.debug("Loaded clogman chat icon at offset {}", chatIconOffset);
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        if (event.getGameState() == GameState.LOGGING_IN)
        {
            loggingIn = true;
        }

        if (event.getGameState() == GameState.LOGGED_IN && loggingIn)
        {
            loggingIn = false;

            // Load chat icon when client is ready
            clientThread.invokeLater(() -> {
                loadChatIcon();
                return true;
            });

            // Use invokeLater with retry - player object may not be ready immediately
            clientThread.invokeLater(this::tryLoadUnlockedItems);
        }
        else if (event.getGameState() == GameState.HOPPING)
        {
            forgetNotification();
        }
        else if (event.getGameState() == GameState.LOADING)
        {
            // The scene is about to be loaded again, and every object in it spawned again
            WorldView topLevel = client.getTopLevelWorldView();
            if (topLevel != null)
            {
                trackedObjects.remove(topLevel.getId());
            }
            else
            {
                trackedObjects.clear();
            }
        }
        else if (event.getGameState() == GameState.LOGIN_SCREEN)
        {
            trackedObjects.clear();
            forgetPlayer();
            popupOverlay.clear();
            loggingIn = false;
            usePendingData();
            checkForNewerData();
        }
    }

    @Subscribe
    public void onConfigChanged(ConfigChanged event)
    {
        if (!event.getGroup().equals(CONFIG_GROUP))
        {
            return;
        }

        // Recalculate available items when any restriction setting that changes
        // what counts as unlocked is toggled
        if (event.getKey().equals(KEEP_UP_TO_DATE_KEY))
        {
            onKeepUpToDateChanged();
            return;
        }

        if (UnlockExceptionsMigration.RENAMED_KEYS.containsValue(event.getKey()))
        {
            // Config changes come from the Swing thread; the unlock sets belong to the client thread
            clientThread.invoke(() ->
            {
                recalculateAvailableItems();
                refreshPanel();
            });
        }
    }

    @Subscribe
    public void onScriptCallbackEvent(ScriptCallbackEvent event)
    {
        if (!config.showChatIcon())
        {
            return;
        }

        if (!event.getEventName().equals("setChatboxInput"))
        {
            return;
        }

        // Ensure icon is loaded
        if (chatIconOffset == -1)
        {
            loadChatIcon();
            if (chatIconOffset == -1)
            {
                return; // Still failed to load
            }
        }

        Widget chatboxInput = client.getWidget(ComponentID.CHATBOX_INPUT);
        if (chatboxInput == null)
        {
            return;
        }

        Player player = client.getLocalPlayer();
        if (player == null || player.getName() == null)
        {
            return;
        }

        String text = chatboxInput.getText();
        int colonIdx = text.indexOf(':');
        if (colonIdx == -1)
        {
            return;
        }

        // Get the current name portion (may include channel prefix like "[CC]")
        String namePortion = text.substring(0, colonIdx);

        // Avoid adding icon if already present
        if (namePortion.contains("<img=" + chatIconOffset + ">"))
        {
            return;
        }

        // Insert icon at the beginning of the name
        String newText = "<img=" + chatIconOffset + ">" + namePortion + text.substring(colonIdx);
        chatboxInput.setText(newText);
    }

    /**
     * Attempts to load unlocked items. Returns true if successful (to stop retrying).
     * RuneLite's invokeLater will keep retrying while this returns false.
     */
    private boolean tryLoadUnlockedItems()
    {
        // Check if player is ready
        if (client.getLocalPlayer() == null || client.getLocalPlayer().getName() == null)
        {
            // Player not ready yet - return false to retry
            return false;
        }

        addLiveLogItems();
        loadUnlockedItems();
        recalculateAvailableItems();
        warnAboutEquippedItems();
        warnAboutPrayers();
        warnAboutCarryingHorn();
        warnIfNotificationsOff();

        DataSwitch target = dataSwitch;
        Integer updatedRevision = target != null ? target.takeUpdatedRevision() : null;
        if (updatedRevision != null)
        {
            sendDataUpdatedMessage(updatedRevision);
        }

        // Send reminder to open collection log if no items synced yet
        if (unlockedClogItems.isEmpty())
        {
            sendReminderMessage();
        }

        refreshPanel();

        return true; // Stop retrying
    }

    private void sendDataUpdatedMessage(int revision)
    {
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman Mode: ")
            .append(ChatColorType.NORMAL)
            .append("Restricted item data updated to revision " + revision + ".")
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    private void sendReminderMessage()
    {
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman Mode: ")
            .append(ChatColorType.NORMAL)
            .append("Open your Collection Log to sync your unlocks!")
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    /**
     * Adds what the game knows that the data doesn't: collection log slots from an update that came
     * out after it, then the Grand Exchange item sets with restricted pieces. Must be called on the
     * client thread.
     */
    private void addLiveLogItems()
    {
        // Other worlds can have a different log
        if (!isStandardWorld())
        {
            return;
        }

        if (!liveSlotsRead)
        {
            addLiveLogSlots();
        }
        // After the slots, so a set made of new log items is restricted too
        if (!liveItemSetsRead)
        {
            addLiveItemSets();
        }
    }

    private void addLiveLogSlots()
    {
        try
        {
            List<ClogIndex.LogSlot> slots = LiveLogReader.read(client);
            liveSlotsRead = true;
            ClogIndex index = clogIndex;
            if (!index.agreesWith(slots))
            {
                log.warn("Ignoring the game's collection log, it has little in common with the data ({} slots)", slots.size());
                return;
            }
            ClogIndex withSlots = index.withSlots(slots);
            if (withSlots != index && liveItemSetsRead)
            {
                // The sets were worked out without these slots, so they are worked out again
                RestrictionData data = dataSwitch.inUse();
                withSlots = new ClogIndex(data.collectionLogItems, data.derivedItems).withSlots(slots);
                liveItemSetsRead = false;
            }
            if (withSlots != index)
            {
                int added = withSlots.items.size() - index.items.size();
                if (added > 0)
                {
                    log.info("Added {} collection log items missing from the data", added);
                }
                else
                {
                    log.info("Added IDs missing from the data to collection log items of the same name");
                }
                clogIndex = withSlots;
            }
        }
        catch (RuntimeException e)
        {
            // The data works without it
            log.warn("Could not read the game's collection log", e);
        }
    }

    /**
     * Restricts the item sets with a restricted piece, which the data has no recipe for.
     */
    private void addLiveItemSets()
    {
        try
        {
            List<ClogIndex.ItemSet> sets = LiveItemSetsReader.read(client);
            // None at all means the game hasn't got them to hand yet
            liveItemSetsRead = !sets.isEmpty();
            ClogIndex index = clogIndex;
            ClogIndex withSets = index.withItemSets(sets);
            if (withSets != index)
            {
                log.info("Restricted {} item sets with a restricted piece", withSets.derivedItems.size() - index.derivedItems.size());
                clogIndex = withSets;
            }
        }
        catch (RuntimeException e)
        {
            // The data works without it
            log.warn("Could not read the game's item sets", e);
        }
    }

    /**
     * Forgets the current player's unlocks, on logout or shutdown.
     */
    private void forgetPlayer()
    {
        clearSavedItems();
        availableItems = Collections.emptySet();
        unlocksLoaded = false;
        equippedWarnings.reset();
        warnedPrayers.clear();
        warnedCarryingHorn = false;
        warnedNotificationsOff = false;
        forgetNotification();
        warnedBoatParts.clear();
    }

    private void clearSavedItems()
    {
        savedUnlocked.clear();
        savedManuallyAdded.clear();
        savedManuallyRemoved.clear();
    }

    private void loadUnlockedItems()
    {
        clearSavedItems();

        String playerName = getPlayerConfigKey();
        if (playerName == null)
        {
            log.warn("Cannot load unlocked items - player name is null");
            return;
        }

        Map<Integer, ClogItem> items = clogIndex.items;
        SavedItemsStore store = savedItemsStore();
        store.load(playerName + "." + UNLOCKED_ITEMS_KEY, savedUnlocked, items::containsKey);
        store.load(playerName + "." + MANUALLY_ADDED_KEY, savedManuallyAdded, items::containsKey);
        store.load(playerName + "." + MANUALLY_REMOVED_KEY, savedManuallyRemoved, items::containsKey);
        unlocksLoaded = true;

        log.info("Loaded {} unlocked items ({} manual, {} locked) for player {}",
            unlockedClogItems.size(), manuallyAdded.size(), manuallyRemoved.size(), playerName);
    }

    private SavedItemsStore savedItemsStore()
    {
        return new SavedItemsStore(gson,
            key -> configManager.getConfiguration(CONFIG_GROUP, key),
            (key, text) -> configManager.setConfiguration(CONFIG_GROUP, key, text));
    }

    private void saveUnlockedItems()
    {
        String playerName = getPlayerConfigKey();
        if (playerName == null)
        {
            log.warn("Cannot save unlocked items - player name is null");
            return;
        }

        SavedItemsStore store = savedItemsStore();
        store.save(playerName + "." + UNLOCKED_ITEMS_KEY, savedUnlocked);
        store.save(playerName + "." + MANUALLY_ADDED_KEY, savedManuallyAdded);
        store.save(playerName + "." + MANUALLY_REMOVED_KEY, savedManuallyRemoved);

        log.debug("Saved {} unlocked items ({} manual, {} locked) for {}",
            unlockedClogItems.size(), manuallyAdded.size(), manuallyRemoved.size(), playerName);
    }

    private void refreshPanel()
    {
        ClogmanPanel currentPanel = panel;
        if (currentPanel != null)
        {
            currentPanel.refresh();
        }
    }

    private String getPlayerConfigKey()
    {
        Player player = client.getLocalPlayer();
        if (player == null)
        {
            return null;
        }
        return player.getName();
    }

    /**
     * Check if a clog item is "effectively unlocked" - either directly unlocked
     * or craftable from other effectively unlocked clog items.
     * Used for dependency checking, NOT for display (sidebar shows actual unlocks only).
     */
    public boolean isEffectivelyUnlocked(int clogItemId)
    {
        return isEffectivelyUnlocked(clogItemId, new HashSet<>());
    }

    private boolean isEffectivelyUnlocked(int clogItemId, Set<Integer> visited)
    {
        // A manual lock is authoritative - the exemptions below must not override
        // it, or the sidebar would list an item as manually locked while the game
        // still let you use it. Checked inside the recursion so the veto also
        // blocks any craftable-from path that would route through this item.
        if (manuallyRemoved.contains(clogItemId))
        {
            return false;
        }

        // Direct unlock - always counts
        if (unlockedClogItems.contains(clogItemId))
        {
            return true;
        }

        // Not a clog item we know about
        ClogItem clogItem = clogIndex.items.get(clogItemId);
        if (clogItem == null)
        {
            return false;
        }

        // Unlock All Clue Items exception
        if (config.unlockAllClueItems() && isClueItem(clogItem))
        {
            return true;
        }

        // Unlock All Shop-Buyable Items exception - buying it generally doesn't
        // credit the collection log, so the player can legitimately own one
        // without the unlock
        if (config.unlockAllShopBuyable() && clogItem.isShopBuyable())
        {
            return true;
        }

        // Cycle detection - prevent infinite recursion
        if (visited.contains(clogItemId))
        {
            return false;
        }
        visited.add(clogItemId);

        // Unlock When Craftable exception: check if any crafting recipe is satisfiable
        if (config.unlockCraftableClogItems())
        {
            List<List<Integer>> recipes = clogItem.getCraftableFrom();
            for (List<Integer> recipe : recipes)
            {
                boolean recipeWorks = true;
                for (int depId : recipe)
                {
                    // Create new visited set for each branch
                    if (!isEffectivelyUnlocked(depId, new HashSet<>(visited)))
                    {
                        recipeWorks = false;
                        break;
                    }
                }
                if (recipeWorks)
                {
                    return true;
                }
            }
        }

        return false;
    }

    /**
     * Get a derived item's dependency sets under the current drop setting.
     * Every caller must go through this so the "why is this locked" messages
     * can't contradict what recalculateAvailableItems actually did.
     */
    public List<List<Integer>> getEffectiveDependencies(DerivedItem derived)
    {
        return derived.getEffectiveDependencies(config.unlockAllDropObtainable());
    }

    /**
     * Recalculates which items are available based on current unlocks
     */
    public void recalculateAvailableItems()
    {
        ClogIndex index = clogIndex;
        Set<Integer> available = new HashSet<>();

        // Add clog items that are effectively unlocked (actual OR craftable from actual)
        // This allows using e.g. Onyx if you have Uncut onyx
        for (Map.Entry<Integer, ClogItem> entry : index.items.entrySet())
        {
            if (isEffectivelyUnlocked(entry.getKey()))
            {
                // Add all variant IDs for this clog item
                available.addAll(entry.getValue().getAllIds());
                available.add(entry.getKey());
            }
        }

        // Check derived items - available if any dependency set has all deps unlocked (OR of AND).
        // Only the IDs the derived item owns: a collection log item's own ID follows its own unlock.
        for (DerivedItem derived : index.derivedItems)
        {
            if (isDerivedAvailable(derived))
            {
                for (Integer id : derived.getAllItemIds())
                {
                    if (index.owns(derived, id))
                    {
                        available.add(id);
                    }
                }
            }
        }

        availableItems = Collections.unmodifiableSet(available);
        log.debug("Recalculated available items: {} total", available.size());
    }

    private boolean isDerivedAvailable(DerivedItem derived)
    {
        List<List<Integer>> depSets = getEffectiveDependencies(derived);
        // No dependencies under the current setting - unrestricted
        if (depSets.isEmpty())
        {
            return true;
        }
        for (List<Integer> depSet : depSets)
        {
            if (depSet.stream().allMatch(this::isEffectivelyUnlocked))
            {
                return true;
            }
        }
        return false;
    }

    /**
     * Unlocks a collection log item
     */
    public void unlockItem(int itemId, boolean isManual)
    {
        unlockItems(Collections.singletonList(itemId), isManual);
    }

    /**
     * Unlocks several collection log items as one event: one save, one chat message and one
     * popup, so a batch of manual unlocks from the side panel doesn't spam.
     */
    public void unlockItems(Collection<Integer> itemIds, boolean isManual)
    {
        List<String> unlockedNames = new ArrayList<>();
        for (int itemId : itemIds)
        {
            ClogItem item = clogIndex.items.get(itemId);
            if (item == null || !unlockedClogItems.add(itemId))
            {
                continue;
            }

            log.info("Unlocked collection log item: {} (ID: {})", item.name, itemId);
            unlockedNames.add(item.name);

            // Re-unlocking a manually locked item restores it; only a genuinely new manual unlock is tracked
            boolean wasManuallyLocked = manuallyRemoved.remove(itemId);
            if (isManual && !wasManuallyLocked)
            {
                manuallyAdded.add(itemId);
            }
        }

        if (unlockedNames.isEmpty())
        {
            return;
        }

        // Capture items available before recalculation (never changed, only replaced)
        Set<Integer> previouslyAvailable = availableItems;

        saveUnlockedItems();
        recalculateAvailableItems();

        List<String> extraUnlocks = findNewlyAvailable(previouslyAvailable, itemIds);

        if (config.chatMessageOnUnlock())
        {
            sendUnlockMessage(unlockedNames);
        }

        if (config.showNewlyAvailable() && !extraUnlocks.isEmpty())
        {
            sendNewlyAvailableMessage(extraUnlocks);
        }

        // On-screen popup, only when the unlock made something else available. Manual unlocks
        // never get a native popup, so the overlay shows them standalone. The panel may call
        // this off the client thread (and while logged out), so hop onto it for the overlay.
        if (config.showUnlockPopup() && !extraUnlocks.isEmpty() && client.getGameState() == GameState.LOGGED_IN)
        {
            final boolean expectNativePopup = !isManual;
            final String firstName = unlockedNames.get(0);
            clientThread.invoke(() -> popupOverlay.enqueue(firstName, extraUnlocks, expectNativePopup));
        }

        refreshPanel();
    }

    /**
     * Names of everything an unlock made available other than the unlocked item itself: other
     * collection log items now effectively unlocked (e.g. Onyx once Uncut onyx is unlocked) and
     * derived items whose dependencies are now met. Sorted alphabetically.
     */
    private List<String> findNewlyAvailable(Set<Integer> previouslyAvailable, Collection<Integer> unlockedItemIds)
    {
        List<String> names = new ArrayList<>();
        ClogIndex index = clogIndex;

        for (Map.Entry<Integer, ClogItem> entry : index.items.entrySet())
        {
            if (!unlockedItemIds.contains(entry.getKey()) && isNewlyAvailable(entry.getKey(), previouslyAvailable))
            {
                names.add(entry.getValue().name);
            }
        }

        for (DerivedItem derived : index.derivedItems)
        {
            for (Integer id : derived.getAllItemIds())
            {
                if (index.owns(derived, id))
                {
                    if (isNewlyAvailable(id, previouslyAvailable))
                    {
                        names.add(capitalize(derived.name));
                    }
                    break;
                }
            }
        }

        names.sort(String::compareToIgnoreCase);
        return names;
    }

    private boolean isNewlyAvailable(int itemId, Set<Integer> previouslyAvailable)
    {
        return availableItems.contains(itemId) && !previouslyAvailable.contains(itemId);
    }

    /**
     * Send chat message about newly available items
     */
    private void sendNewlyAvailableMessage(List<String> items)
    {
        // Show up to 3 items explicitly, then "and X more"
        int showCount = Math.min(items.size(), 3);
        int remaining = items.size() - showCount;
        String list = String.join(", ", items.subList(0, showCount))
            + (remaining > 0 ? " and " + remaining + " more" : "");

        String message = new ChatMessageBuilder()
            .append(ChatColorType.NORMAL)
            .append("New items unlocked: ")
            .append(ChatColorType.HIGHLIGHT)
            .append(list)
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    /**
     * Capitalize the first letter of a string
     */
    private String capitalize(String input)
    {
        if (input == null || input.isEmpty())
        {
            return input;
        }
        return Character.toUpperCase(input.charAt(0)) + input.substring(1);
    }

    /**
     * Locks an item (moves from unlocked to manually locked)
     * Used when user wants to lock an item they actually have in their clog
     */
    public void lockItem(int itemId)
    {
        if (lockQuietly(itemId))
        {
            saveUnlockedItems();
            recalculateAvailableItems();

            refreshPanel();
        }
    }

    /**
     * Locks an item without saving or refreshing, so a batch (e.g. an import) can do that once.
     * Returns whether the item was unlocked.
     */
    private boolean lockQuietly(int itemId)
    {
        if (!unlockedClogItems.remove(itemId))
        {
            return false;
        }

        ClogItem item = clogIndex.items.get(itemId);
        log.info("Locked item: {} (ID: {})", item != null ? item.name : "Unknown", itemId);

        // Check if this was a manual unlock (not from clog)
        boolean wasManuallyAdded = manuallyAdded.remove(itemId);

        // Only add to manually removed if it wasn't a manual unlock
        // (i.e., it's from the actual collection log)
        if (!wasManuallyAdded)
        {
            manuallyRemoved.add(itemId);
        }
        return true;
    }

    /**
     * Resets all unlocks (for panel use)
     */
    public void resetAllUnlocks()
    {
        int count = unlockedClogItems.size();
        clearSavedItems();
        saveUnlockedItems();
        recalculateAvailableItems();
        log.info("Reset all unlocks. Cleared {} items.", count);

        refreshPanel();
    }

    /**
     * Resets only manual changes (re-adds locked items, removes manual additions)
     */
    public void resetManualChanges()
    {
        int addedCount = manuallyAdded.size();
        int removedCount = manuallyRemoved.size();

        // Re-add manually locked items (they're back in the unlocked list)
        savedUnlocked.addAll(savedManuallyRemoved);

        // Remove manual additions (they weren't real)
        savedUnlocked.removeAll(savedManuallyAdded);

        // Clear manual tracking
        savedManuallyAdded.clear();
        savedManuallyRemoved.clear();

        saveUnlockedItems();
        recalculateAvailableItems();

        log.info("Reset manual changes. Re-added {} locked items, removed {} manual additions.",
            removedCount, addedCount);

        refreshPanel();
    }

    // === EXPORT / IMPORT ===

    /**
     * Writes the unlock state to a file as item ID -> name maps. IDs are what import reads;
     * names are only there for humans. Nothing about the account goes in.
     */
    public void writeExport(Filepath file) throws IOException
    {
        // Including saved IDs the current data doesn't know, so they aren't lost either
        Set<Integer> real = savedUnlocked.all();
        real.removeAll(savedManuallyAdded.all());

        Export export = new Export();
        export.formatVersion = Export.FORMAT_VERSION;
        export.unlocks = names(real);
        export.manualUnlocks = names(savedManuallyAdded.all());
        export.manualLocks = names(savedManuallyRemoved.all());

        export.write(gson, file);
        log.info("Exported {} unlocks, {} manual unlocks and {} locks to {}",
            real.size(), export.manualUnlocks.size(), export.manualLocks.size(), file);
    }

    private Map<Integer, String> names(Collection<Integer> itemIds)
    {
        Map<Integer, String> names = new HashMap<>();
        for (Integer itemId : itemIds)
        {
            ClogItem item = clogIndex.items.get(itemId);
            names.put(itemId, item != null ? item.name : "Unknown");
        }

        Map<Integer, String> sorted = new LinkedHashMap<>();
        names.entrySet().stream()
            .sorted(Map.Entry.comparingByValue(String::compareToIgnoreCase))
            .forEach(e -> sorted.put(e.getKey(), e.getValue()));
        return sorted;
    }

    /**
     * The directory export and import dialogs start in.
     */
    public Filepath getExportDirectory() throws IOException
    {
        Filepath directory = getPluginDirectory();
        directory.createDirectories();
        return directory;
    }

    public Export readExport(Filepath file) throws IOException
    {
        return Export.read(gson, file);
    }

    /**
     * Works out what an import would change here without touching anything. Imported locks only
     * apply to items unlocked here (as lockItem does); imported unlocks never override a local
     * lock and are always treated as manual, so the clog sync can confirm them later.
     */
    public ImportSummary previewImport(Export export)
    {
        ImportSummary summary = new ImportSummary();
        for (Integer id : export.manualLocks.keySet())
        {
            Integer itemId = clogIndex.findById(id);
            if (itemId == null)
            {
                summary.unknown++;
            }
            else if (unlockedClogItems.contains(itemId))
            {
                summary.locks.add(itemId);
            }
        }
        collectImportUnlocks(export.unlocks.keySet(), summary, summary.clogUnlocks);
        collectImportUnlocks(export.manualUnlocks.keySet(), summary, summary.manualUnlocks);
        return summary;
    }

    private void collectImportUnlocks(Collection<Integer> ids, ImportSummary summary, Set<Integer> into)
    {
        for (Integer id : ids)
        {
            Integer itemId = clogIndex.findById(id);
            if (itemId == null)
            {
                summary.unknown++;
            }
            else if (summary.locks.contains(itemId) || manuallyRemoved.contains(itemId))
            {
                summary.skippedLocked++;
            }
            else if (!unlockedClogItems.contains(itemId) && !summary.clogUnlocks.contains(itemId))
            {
                into.add(itemId);
            }
        }
    }

    public void applyImport(ImportSummary summary, boolean clogUnlocks, boolean manualUnlocks, boolean locks)
    {
        int locked = 0;
        if (locks)
        {
            for (Integer itemId : summary.locks)
            {
                if (lockQuietly(itemId))
                {
                    locked++;
                }
            }
        }

        List<Integer> unlockIds = new ArrayList<>();
        if (clogUnlocks)
        {
            unlockIds.addAll(summary.clogUnlocks);
        }
        if (manualUnlocks)
        {
            unlockIds.addAll(summary.manualUnlocks);
        }
        log.info("Importing {} unlocks and {} locks", unlockIds.size(), locked);

        // unlockItems saves, recalculates and refreshes; locks on their own need that done here
        if (!unlockIds.isEmpty())
        {
            unlockItems(unlockIds, true);
        }
        else if (locked > 0)
        {
            saveUnlockedItems();
            recalculateAvailableItems();

            refreshPanel();
        }
    }

    private void sendUnlockMessage(List<String> itemNames)
    {
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman: ")
            .append(ChatColorType.NORMAL)
            .append("Unlocked ")
            .append(ChatColorType.HIGHLIGHT)
            .append(joinNames(itemNames))
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    /**
     * Checks if an item is available (unlocked or dependencies met)
     */
    public boolean isItemAvailable(int itemId)
    {
        // Items not in our data are always available. Called from the Swing thread too, so this
        // must not canonicalize: callers on the client thread use isLockedInGame instead.
        ClogIndex index = clogIndex;
        if (index.findById(itemId) == null && index.findDerived(itemId) == null)
        {
            return true;
        }

        return availableItems.contains(itemId);
    }

    /**
     * Whether an item as the game shows it is locked: a noted, placeholder or worn item counts as
     * the item itself. Must be called on the client thread.
     */
    boolean isLockedInGame(int itemId)
    {
        return itemId > 0 && isItemLocked(itemManager.canonicalize(itemId));
    }

    /**
     * Checks if an item is locked (restricted)
     */
    public boolean isItemLocked(int itemId)
    {
        return !isItemAvailable(itemId);
    }

    /**
     * Checks if a clog item is from the Treasure Trails (Clues) section
     */
    private boolean isClueItem(ClogItem item)
    {
        if (item == null || item.tabs == null)
        {
            return false;
        }
        for (String tab : item.tabs)
        {
            if (tab.contains("Treasure Trail"))
            {
                return true;
            }
        }
        return false;
    }

    // === MENU ENTRY FILTERING FOR USAGE RESTRICTION ===

    @Subscribe
    public void onMenuEntryAdded(MenuEntryAdded event)
    {
        MenuEntry entry = event.getMenuEntry();
        if (blockedPohFixture(entry.getType(), entry.getIdentifier(), entry.getOption()) != null
            || blockedSailingFacility(entry.getType(), entry.getIdentifier(), entry.getOption()) != null)
        {
            entry.setOption(ColorUtil.prependColorTag(entry.getOption(), Color.GRAY));
            entry.setDeprioritized(true);
            return;
        }

        if (!config.restrictItemUsage() || !isStandardWorld())
        {
            return;
        }

        // A worn item keeps only the options that manage it or take resources out of it
        int wornSlot = WornItems.slotOf(entry.getParam1());
        if (wornSlot >= 0)
        {
            if (WornItems.isBlockedOption(entry.getType(), entry.getOption()) && isLockedInGame(wornItemId(wornSlot)))
            {
                entry.setOption(ColorUtil.prependColorTag(entry.getOption(), Color.GRAY));
                entry.setDeprioritized(true);
            }
            return;
        }

        int itemId = getItemIdFromMenuEntry(entry);

        if (isLockedInGame(itemId))
        {
            String option = Text.removeTags(entry.getOption()).toLowerCase();
            if (isRestrictedAction(option))
            {
                // Gray out the option and deprioritize it
                entry.setOption(ColorUtil.prependColorTag(entry.getOption(), Color.GRAY));
                entry.setDeprioritized(true);
            }
        }
    }

    @Subscribe
    public void onMenuOptionClicked(MenuOptionClicked event)
    {
        // Non-standard worlds (PvP Arena, Deadman, etc.) hand out temporary or
        // separate loadouts unrelated to the account's real unlocks - never restrict there
        if (!isStandardWorld())
        {
            return;
        }

        // Block buying locked items from Grand Exchange search results. The rows stay visible
        // (greyed out), so the click has to be caught here.
        if (config.restrictGrandExchange() && event.getParam1() == ComponentID.CHATBOX_GE_SEARCH_RESULTS
            && isAtGrandExchange())
        {
            Widget results = client.getWidget(ComponentID.CHATBOX_GE_SEARCH_RESULTS);
            int itemId = results != null
                ? GrandExchangeResults.itemId(results.getDynamicChildren(), GrandExchangeResults.groupStart(event.getParam0()))
                : -1;
            if (isLockedInGame(itemId))
            {
                event.consume();
                sendLockedMessage("buy", itemManager.canonicalize(itemId));
                return;
            }
        }

        // Block confirming a buy offer for a locked item, which catches the routes that skip the
        // search results ("Buy again" from the history, modifying an offer). Selling is never blocked.
        if (config.restrictGrandExchange() && GrandExchangeResults.isOfferConfirm(event.getParam1()))
        {
            int itemId = client.getVarpValue(VarPlayerID.TRADINGPOST_SEARCH);
            if (GrandExchangeResults.blocksBuyOffer(client.getVarbitValue(VarbitID.GE_NEWOFFER_TYPE), itemId,
                this::isLockedInGame))
            {
                event.consume();
                sendLockedMessage("buy", itemManager.canonicalize(itemId));
                return;
            }
        }

        PohFixture fixture = blockedPohFixture(event.getMenuAction(), event.getId(), event.getMenuOption());
        if (fixture != null)
        {
            event.consume();
            sendFixtureLockedMessage(fixture);
            return;
        }

        SailingFacility facility = blockedSailingFacility(event.getMenuAction(), event.getId(), event.getMenuOption());
        if (facility != null)
        {
            event.consume();
            sendFacilityLockedMessage("Cannot use " + facility.getName(), facility);
            return;
        }

        if (blockPrayerClick(event))
        {
            return;
        }

        // Block usage of locked items
        if (config.restrictItemUsage())
        {
            int wornSlot = WornItems.slotOf(event.getParam1());
            if (wornSlot >= 0)
            {
                int itemId = wornItemId(wornSlot);
                if (WornItems.isBlockedOption(event.getMenuAction(), event.getMenuOption()) && isLockedInGame(itemId))
                {
                    event.consume();
                    sendLockedMessage("use", itemManager.canonicalize(itemId));
                }
                return;
            }

            String option = Text.removeTags(event.getMenuOption()).toLowerCase();
            if (isRestrictedAction(option))
            {
                int itemId = event.getItemId();
                if (isLockedInGame(itemId))
                {
                    event.consume();
                    sendLockedMessage("use", itemManager.canonicalize(itemId));
                    return;
                }
            }
        }

        // Block bank withdrawal of locked items
        if (config.restrictBankWithdraw())
        {
            String option = Text.removeTags(event.getMenuOption()).toLowerCase();
            if (option.startsWith("withdraw"))
            {
                // A potion storage row holds the Withdraw options, but not the potion
                int itemId = event.getParam1() == net.runelite.api.gameval.InterfaceID.Bankmain.POTIONSTORE_ITEMS
                    ? potionStorageItemId(event.getParam0()) : event.getItemId();
                if (isLockedInGame(itemId))
                {
                    event.consume();
                    sendLockedMessage("withdraw", itemManager.canonicalize(itemId));
                }
            }
        }
    }

    /**
     * The item in a worn items container slot, or -1 if it is empty.
     */
    private int wornItemId(int slot)
    {
        ItemContainer worn = client.getItemContainer(net.runelite.api.gameval.InventoryID.WORN);
        Item item = worn != null ? worn.getItem(slot) : null;
        return item != null ? item.getId() : -1;
    }

    private int potionStorageItemId(int childIndex)
    {
        Widget potions = client.getWidget(net.runelite.api.gameval.InterfaceID.Bankmain.POTIONSTORE_ITEMS);
        return PotionStorage.itemId(potions != null ? potions.getDynamicChildren() : null, childIndex);
    }

    // === PRAYER RESTRICTION ===

    /**
     * Whether a prayer is restricted: the account has it, but its Collection Log item is locked.
     * Must be called on the client thread.
     */
    boolean isPrayerRestricted(PrayerRestriction prayer)
    {
        return config.restrictPrayers() && unlocksLoaded && isStandardWorld()
            && client.getVarbitValue(prayer.getUnlockVarbit()) == 1 && isLockedInGame(prayer.getItemId());
    }

    /**
     * Blocks turning a restricted prayer on and choosing to give up a locked Horn of Bran. Prayers
     * are never turned off for the player. Returns whether the click was blocked.
     */
    private boolean blockPrayerClick(MenuOptionClicked event)
    {
        if (!config.restrictPrayers() || !unlocksLoaded)
        {
            return false;
        }

        if (event.getMenuAction() == MenuAction.WIDGET_CONTINUE
            && event.getParam1() == net.runelite.api.gameval.InterfaceID.Chatmenu.OPTIONS)
        {
            if (isLockedInGame(PrayerRestriction.ZEAL.getItemId()) && isHornOfBranConfirm(event.getParam0()))
            {
                event.consume();
                sendClogmanMessage("Horn of Bran is locked - choosing Yes would unlock Zeal.");
                return true;
            }
            return false;
        }

        int groupId = event.getParam1() >>> 16;
        if (!PrayerRestriction.isPrayerInterface(groupId))
        {
            return false;
        }
        // The quick-prayers of the Ruinous Powers book are kept apart and hold none of these prayers
        int quickPrayers = client.getVarbitValue(VarbitID.PRAYERBOOK) == 0
            ? client.getVarbitValue(VarbitID.QUICKPRAYER_SELECTED) : 0;
        List<PrayerRestriction> blocked = PrayerRestriction.blockedByClick(groupId, event.getMenuOption(),
            event.getMenuTarget(), quickPrayers, this::isPrayerRestricted);
        if (blocked.isEmpty())
        {
            return false;
        }

        event.consume();
        if (PrayerRestriction.ORB_GROUPS.contains(groupId))
        {
            List<String> names = new ArrayList<>();
            for (PrayerRestriction prayer : blocked)
            {
                names.add(prayer.getPrayerName());
            }
            sendClogmanMessage("Cannot activate quick-prayers - untick " + String.join(", ", names)
                + " in Setup first, as " + (blocked.size() == 1 ? "its prayer scroll is" : "their prayer scrolls are")
                + " locked!");
        }
        else
        {
            PrayerRestriction prayer = blocked.get(0);
            sendClogmanMessage("Cannot activate " + prayer.getPrayerName() + " - " + prayer.getItemName()
                + " is locked!");
        }
        return true;
    }

    private boolean isHornOfBranConfirm(int optionIndex)
    {
        Widget options = client.getWidget(net.runelite.api.gameval.InterfaceID.Chatmenu.OPTIONS);
        Widget[] children = options != null ? options.getDynamicChildren() : null;
        // The title is the first child and the options follow it
        if (children == null || optionIndex <= 0 || optionIndex >= children.length
            || children[0] == null || children[optionIndex] == null)
        {
            return false;
        }
        return PrayerRestriction.isHornOfBranConfirm(children[0].getText(), children[optionIndex].getText());
    }

    @Subscribe
    public void onVarbitChanged(VarbitChanged event)
    {
        if (event.getVarpId() == VarPlayerID.COLLECTION_COUNT)
        {
            // A new slot the game told the player nothing about
            warnIfNotificationsOff();
            return;
        }

        for (PrayerRestriction prayer : PrayerRestriction.values())
        {
            if (event.getVarbitId() == prayer.getActiveVarbit() || event.getVarbitId() == prayer.getUnlockVarbit())
            {
                warnAboutPrayers();
                return;
            }
        }
    }

    /**
     * Prayers are never turned off for the player, so tell them once per session when a restricted
     * prayer is on. Must be called on the client thread.
     */
    private void warnAboutPrayers()
    {
        for (PrayerRestriction prayer : PrayerRestriction.activeRestricted(client::getVarbitValue, this::isPrayerRestricted))
        {
            if (warnedPrayers.add(prayer))
            {
                sendClogmanMessage(prayer.isHardBlocked()
                    ? prayer.getPrayerName() + " is on, but " + prayer.getItemName() + " is locked!"
                    : "Zeal is allowed (it replaces Piety), but Horn of Bran is not in your collection log.");
            }
        }
    }

    /**
     * Tells the player once per session when they carry a locked Horn of Bran, which Camelot would
     * trade for Zeal. Must be called on the client thread.
     */
    private void warnAboutCarryingHorn()
    {
        PrayerRestriction zeal = PrayerRestriction.ZEAL;
        if (warnedCarryingHorn || !config.restrictPrayers() || !unlocksLoaded || !isStandardWorld()
            || client.getVarbitValue(zeal.getUnlockVarbit()) == 1 || !isLockedInGame(zeal.getItemId()))
        {
            return;
        }
        ItemContainer inventory = client.getItemContainer(net.runelite.api.gameval.InventoryID.INV);
        if (inventory != null && inventory.contains(zeal.getItemId()))
        {
            warnedCarryingHorn = true;
            sendClogmanMessage("You are carrying a locked Horn of Bran. Entering Camelot will offer to unlock Zeal"
                + " with it: choose No.");
        }
    }

    private void sendClogmanMessage(String text)
    {
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman: ")
            .append(ChatColorType.NORMAL)
            .append(text)
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    // === POH FIXTURE RESTRICTION ===

    /**
     * The locked fixture an object is, resolving its impostor, or null. Must be called on the
     * client thread.
     */
    PohFixture lockedPohFixture(TileObject object)
    {
        return lockedPohFixture(object.getId());
    }

    private PohFixture lockedPohFixture(int objectId)
    {
        if (!config.restrictPohFixtures() || !unlocksLoaded || !isStandardWorld())
        {
            return null;
        }
        PohFixture fixture = PohFixture.byObjectId(objectId);
        if (fixture == null)
        {
            int impostorId = impostorId(objectId);
            fixture = impostorId != -1 ? PohFixture.byObjectId(impostorId) : null;
        }
        return fixture != null && isLockedInGame(fixture.getItemId()) ? fixture : null;
    }

    /**
     * The ID of the object a multiloc shows now, or -1 if it is no multiloc or shows nothing.
     */
    private int impostorId(int objectId)
    {
        ObjectComposition composition = client.getObjectDefinition(objectId);
        ObjectComposition impostor = composition != null && composition.getImpostorIds() != null
            ? composition.getImpostor() : null;
        return impostor != null ? impostor.getId() : -1;
    }

    /**
     * The locked fixture a menu option would use, or null if it is allowed.
     */
    private PohFixture blockedPohFixture(MenuAction action, int objectId, String option)
    {
        return PohFixture.isBlockedOption(action, option) ? lockedPohFixture(objectId) : null;
    }

    private void sendFixtureLockedMessage(PohFixture fixture)
    {
        ItemComposition itemComp = itemManager.getItemComposition(fixture.getItemId());
        sendClogmanMessage("Cannot use " + fixture.getName() + " - "
            + (itemComp != null ? itemComp.getName() : "its item") + " is locked!");
        sendUnlockOptions(fixture.getItemId());
    }

    // === SAILING FACILITY RESTRICTION ===

    /**
     * The locked boat facility an object is, resolving its impostor, or null. Must be called on the
     * client thread.
     */
    SailingFacility lockedSailingFacility(TileObject object)
    {
        return lockedSailingFacility(object.getId());
    }

    private SailingFacility lockedSailingFacility(int objectId)
    {
        if (!config.restrictSailingFacilities() || !unlocksLoaded || !isStandardWorld())
        {
            return null;
        }
        SailingFacility facility = SailingFacility.byObjectId(objectId);
        if (facility == null)
        {
            int impostorId = impostorId(objectId);
            facility = impostorId != -1 ? SailingFacility.byObjectId(impostorId) : null;
        }
        return facility != null && isAnyItemLocked(facility) ? facility : null;
    }

    // Called each frame by the overlay, so it allocates nothing
    private boolean isAnyItemLocked(SailingFacility facility)
    {
        for (int itemId : facility.getItemIds())
        {
            if (isLockedInGame(itemId))
            {
                return true;
            }
        }
        return false;
    }

    private List<Integer> lockedItems(SailingFacility facility)
    {
        List<Integer> locked = new ArrayList<>();
        for (int itemId : facility.getItemIds())
        {
            if (isLockedInGame(itemId))
            {
                locked.add(itemId);
            }
        }
        return locked;
    }

    /**
     * The locked interactive facility a menu option would use, or null if it is allowed. Passive
     * boat parts are never blocked.
     */
    private SailingFacility blockedSailingFacility(MenuAction action, int objectId, String option)
    {
        if (!PohFixture.isObjectOption(action))
        {
            return null;
        }
        SailingFacility facility = lockedSailingFacility(objectId);
        return facility != null && facility.blocks(action, option) ? facility : null;
    }

    /**
     * The boat a WorldView belongs to, or null for the main world.
     */
    WorldEntity worldEntityOf(WorldView worldView)
    {
        WorldView topLevel = client.getTopLevelWorldView();
        if (worldView == null || topLevel == null || worldView.getId() == topLevel.getId())
        {
            return null;
        }
        return topLevel.worldEntities().byIndex(worldView.getId());
    }

    boolean isOwnBoat(WorldView worldView)
    {
        WorldEntity boat = worldEntityOf(worldView);
        return boat != null && boat.getOwnerType() == WorldEntity.OWNER_TYPE_SELF_PLAYER;
    }

    // "<lead> - A and B are locked!", then how to unlock them
    private void sendFacilityLockedMessage(String lead, SailingFacility facility)
    {
        List<Integer> locked = lockedItems(facility);
        List<String> names = new ArrayList<>();
        Set<String> required = new LinkedHashSet<>();
        for (int itemId : locked)
        {
            ItemComposition itemComp = itemManager.getItemComposition(itemId);
            names.add(itemComp != null ? itemComp.getName() : String.valueOf(itemId));
            required.addAll(getRequiredClogItems(itemId));
        }
        if (names.isEmpty())
        {
            return;
        }
        sendClogmanMessage(lead + " - " + joinNames(names) + (names.size() == 1 ? " is" : " are") + " locked!");
        if (locked.size() == 1)
        {
            sendUnlockOptions(locked.get(0));
        }
        else
        {
            sendUnlockVia(new ArrayList<>(required), "");
        }
    }

    /**
     * Tells the player once a session about each locked passive part of their own boat, which is
     * never blocked.
     */
    private void warnAboutOwnBoat()
    {
        if (!config.restrictSailingFacilities() || !unlocksLoaded || !isStandardWorld())
        {
            return;
        }
        for (Set<TileObject> inView : trackedObjects.values())
        {
            for (TileObject object : inView)
            {
                SailingFacility facility = lockedSailingFacility(object);
                if (facility != null && !facility.isInteractive() && !warnedBoatParts.contains(facility)
                    && isOwnBoat(object.getWorldView()))
                {
                    warnedBoatParts.add(facility);
                    sendFacilityLockedMessage("Your boat has a locked " + facility.getName(), facility);
                }
            }
        }
    }

    @Subscribe
    public void onGameTick(GameTick event)
    {
        warnAboutOwnBoat();
    }

    /**
     * The tracked objects of each WorldView, as a live view.
     */
    Collection<Set<TileObject>> getTrackedObjects()
    {
        return Collections.unmodifiableCollection(trackedObjects.values());
    }

    private void track(TileObject object)
    {
        WorldView worldView = object.getWorldView();
        if (worldView != null && isWorthTracking(object.getId()))
        {
            trackedObjects.computeIfAbsent(worldView.getId(), id -> ConcurrentHashMap.newKeySet()).add(object);
        }
    }

    // Whether an object is or can turn into a POH fixture or a boat facility
    private boolean isWorthTracking(int objectId)
    {
        if (PohFixture.byObjectId(objectId) != null || SailingFacility.byObjectId(objectId) != null)
        {
            return true;
        }
        ObjectComposition composition = client.getObjectDefinition(objectId);
        int[] impostorIds = composition != null ? composition.getImpostorIds() : null;
        return PohFixture.mayBeFixture(objectId, impostorIds) || SailingFacility.mayBeFacility(objectId, impostorIds);
    }

    private void untrack(TileObject object)
    {
        WorldView worldView = object.getWorldView();
        Set<TileObject> inView = worldView != null ? trackedObjects.get(worldView.getId()) : null;
        if (inView != null)
        {
            inView.remove(object);
        }
    }

    // Tracks the objects already in the scene when the plugin starts while logged in
    private void trackLoadedObjects()
    {
        WorldView topLevel = client.getTopLevelWorldView();
        if (topLevel == null)
        {
            return;
        }
        trackLoadedObjects(topLevel);
        if (topLevel.worldViews() != null)
        {
            for (WorldView worldView : topLevel.worldViews())
            {
                trackLoadedObjects(worldView);
            }
        }
    }

    private void trackLoadedObjects(WorldView worldView)
    {
        Scene scene = worldView.getScene();
        Tile[][][] tiles = scene != null ? scene.getTiles() : null;
        if (tiles == null)
        {
            return;
        }
        for (Tile[][] plane : tiles)
        {
            for (Tile[] column : plane)
            {
                for (Tile tile : column)
                {
                    if (tile == null)
                    {
                        continue;
                    }
                    GameObject[] objects = tile.getGameObjects();
                    for (GameObject object : objects != null ? objects : new GameObject[0])
                    {
                        if (object != null)
                        {
                            track(object);
                        }
                    }
                    if (tile.getDecorativeObject() != null)
                    {
                        track(tile.getDecorativeObject());
                    }
                }
            }
        }
    }

    @Subscribe
    public void onGameObjectSpawned(GameObjectSpawned event)
    {
        track(event.getGameObject());
    }

    @Subscribe
    public void onGameObjectDespawned(GameObjectDespawned event)
    {
        untrack(event.getGameObject());
    }

    // The mounted Xeric's talismans are wall decorations
    @Subscribe
    public void onDecorativeObjectSpawned(DecorativeObjectSpawned event)
    {
        track(event.getDecorativeObject());
    }

    @Subscribe
    public void onDecorativeObjectDespawned(DecorativeObjectDespawned event)
    {
        untrack(event.getDecorativeObject());
    }

    // A boat's WorldView: track whatever its scene already holds
    @Subscribe
    public void onWorldViewLoaded(WorldViewLoaded event)
    {
        trackLoadedObjects(event.getWorldView());
    }

    @Subscribe
    public void onWorldViewUnloaded(WorldViewUnloaded event)
    {
        trackedObjects.remove(event.getWorldView().getId());
    }

    // === EQUIPPED ITEM WARNING ===

    @Subscribe
    public void onItemContainerChanged(ItemContainerChanged event)
    {
        if (event.getContainerId() == InventoryID.EQUIPMENT.getId())
        {
            warnAboutEquippedItems();
        }
        else if (event.getContainerId() == net.runelite.api.gameval.InventoryID.INV)
        {
            warnAboutCarryingHorn();
        }
    }

    /**
     * Nothing can be unequipped for the player, so tell them once per item per session when they
     * are wearing a locked item. Must be called on the client thread.
     */
    private void warnAboutEquippedItems()
    {
        if (!unlocksLoaded || !config.restrictItemUsage() || !isStandardWorld())
        {
            return;
        }

        ItemContainer equipment = client.getItemContainer(InventoryID.EQUIPMENT);
        if (equipment == null)
        {
            return;
        }

        List<Integer> itemIds = new ArrayList<>();
        for (Item item : equipment.getItems())
        {
            if (item.getId() > 0)
            {
                itemIds.add(itemManager.canonicalize(item.getId()));
            }
        }
        for (int itemId : equippedWarnings.toWarnAbout(itemIds, this::isItemLocked))
        {
            sendEquippedLockedMessage(itemId);
        }
    }

    private void sendEquippedLockedMessage(int itemId)
    {
        ItemComposition itemComp = itemManager.getItemComposition(itemId);
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman: ")
            .append(ChatColorType.NORMAL)
            .append("You are wearing ")
            .append(ChatColorType.HIGHLIGHT)
            .append(itemComp != null ? itemComp.getName() : "a locked item")
            .append(ChatColorType.NORMAL)
            .append(", which is locked!")
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    private int getItemIdFromMenuEntry(MenuEntry entry)
    {
        // Check the direct item ID field first (works for most item interactions)
        int itemId = entry.getItemId();
        if (itemId > 0)
        {
            return itemId;
        }

        // Try to get item ID from widget (for inventory/bank/equipment items)
        Widget widget = entry.getWidget();
        if (widget != null)
        {
            int widgetItemId = widget.getItemId();
            if (widgetItemId > 0)
            {
                return widgetItemId;
            }
        }

        // Return -1 if no valid item ID found
        // Don't fall back to getIdentifier() as it could be an object/NPC ID
        return -1;
    }

    static boolean isRestrictedAction(String option)
    {
        return RESTRICTED_ACTIONS.contains(option);
    }

    // === GRAND EXCHANGE RESTRICTION ===

    @Subscribe
    public void onGrandExchangeSearched(GrandExchangeSearched event)
    {
        if (!config.restrictGrandExchange() || !isStandardWorld())
        {
            return;
        }

        clientThread.invokeLater(this::filterGrandExchangeResults);
    }

    private void filterGrandExchangeResults()
    {
        if (!isAtGrandExchange())
        {
            return;
        }

        Widget grandExchangeSearchResults = client.getWidget(ComponentID.CHATBOX_GE_SEARCH_RESULTS);
        if (grandExchangeSearchResults == null)
        {
            return;
        }

        // Locked rows stay in the results, greyed out; onMenuOptionClicked blocks clicking them
        GrandExchangeResults.greyOutLocked(grandExchangeSearchResults.getDynamicChildren(), this::isLockedInGame);
    }

    /**
     * The same search widget is reused elsewhere (e.g. sailing's mermaid riddle item search), so
     * only the Grand Exchange itself is restricted.
     */
    private boolean isAtGrandExchange()
    {
        Player player = client.getLocalPlayer();
        return player != null && player.getWorldLocation().getRegionID() == GE_REGION_ID;
    }

    private void sendLockedMessage(String action, int itemId)
    {
        ItemComposition itemComp = itemManager.getItemComposition(itemId);
        String itemName = itemComp != null ? itemComp.getName() : "Unknown item";
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman: ")
            .append(ChatColorType.NORMAL)
            .append("Cannot " + action + " ")
            .append(ChatColorType.HIGHLIGHT)
            .append(itemName)
            .append(ChatColorType.NORMAL)
            .append(" - item is locked!")
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
        sendUnlockOptions(itemId);
    }

    private void sendUnlockOptions(int itemId)
    {
        // Show the way with the fewest missing clog items, and what the alternatives are
        sendUnlockVia(getRequiredClogItems(itemId), describeAlternatives(itemId));
    }

    private void sendUnlockVia(List<String> requiredItems, String alternatives)
    {
        if (!requiredItems.isEmpty())
        {
            String reqMessage = new ChatMessageBuilder()
                .append(ChatColorType.NORMAL)
                .append("Unlock via: ")
                .append(ChatColorType.HIGHLIGHT)
                .append(String.join(", ", requiredItems))
                .append(ChatColorType.NORMAL)
                .append(alternatives)
                .build();

            chatMessageManager.queue(QueuedMessage.builder()
                .type(ChatMessageType.CONSOLE)
                .runeLiteFormattedMessage(reqMessage)
                .build());
        }
    }

    /**
     * Suffix describing the other ways to unlock an item: the crafting recipes for a collection
     * log item (e.g. Oathplate helm from Oathplate shards), or the option count for a derived item.
     */
    private String describeAlternatives(int itemId)
    {
        ClogIndex index = clogIndex;
        Integer primaryClogId = index.findById(itemId);
        if (primaryClogId != null)
        {
            if (!config.unlockCraftableClogItems())
            {
                return "";
            }

            List<String> recipes = new ArrayList<>();
            for (List<Integer> recipe : index.items.get(primaryClogId).getCraftableFrom())
            {
                List<String> ingredients = new ArrayList<>();
                for (int id : recipe)
                {
                    ClogItem ingredient = index.items.get(id);
                    ingredients.add(ingredient != null ? ingredient.name : String.valueOf(id));
                }
                recipes.add(String.join(" + ", ingredients));
            }
            return recipes.isEmpty() ? "" : " (or craft from " + String.join(" / ", recipes) + ")";
        }

        DerivedItem derived = index.findDerived(itemId);
        int options = derived != null ? getEffectiveDependencies(derived).size() : 0;
        return options > 1 ? " (1 of " + options + " options)" : "";
    }

    /**
     * "A", "A and B", or "A, B and C"
     */
    private static String joinNames(List<String> names)
    {
        if (names.size() == 1)
        {
            return names.get(0);
        }
        if (names.size() > 5)
        {
            return String.join(", ", names.subList(0, 5)) + " and " + (names.size() - 5) + " more";
        }
        return String.join(", ", names.subList(0, names.size() - 1)) + " and " + names.get(names.size() - 1);
    }

    /**
     * Get the list of required collection log item names for a locked item.
     * Uses effective unlocking - considers items craftable from other clog items.
     */
    private List<String> getRequiredClogItems(int itemId)
    {
        List<String> required = new ArrayList<>();

        // Check if it's a clog item itself - that beats any derived item with the same ID
        ClogIndex index = clogIndex;
        Integer primaryClogId = index.findById(itemId);
        if (primaryClogId != null)
        {
            ClogItem clogItem = index.items.get(primaryClogId);
            if (clogItem != null && !isEffectivelyUnlocked(primaryClogId))
            {
                required.add(clogItem.name);
            }
            return required;
        }

        // Check if it's a derived item
        DerivedItem derived = index.findDerived(itemId);
        if (derived != null)
        {
            List<List<Integer>> depSets = getEffectiveDependencies(derived);
            if (!depSets.isEmpty())
            {
                // Find the dep set with fewest missing items (closest to complete)
                List<String> bestMissing = null;
                for (List<Integer> depSet : depSets)
                {
                    List<String> missing = new ArrayList<>();
                    for (int depId : depSet)
                    {
                        if (!isEffectivelyUnlocked(depId))
                        {
                            ClogItem clogItem = index.items.get(depId);
                            if (clogItem != null)
                            {
                                missing.add(clogItem.name);
                            }
                        }
                    }

                    if (bestMissing == null || missing.size() < bestMissing.size())
                    {
                        bestMissing = missing;
                        if (missing.isEmpty())
                        {
                            break;  // Found a complete set, no need to check others
                        }
                    }
                }

                if (bestMissing != null)
                {
                    required.addAll(bestMissing);
                }
            }
        }

        return required;
    }

    // === COLLECTION LOG DETECTION ===

    @Subscribe
    public void onWidgetLoaded(WidgetLoaded event)
    {
        int groupId = event.getGroupId();
        if (groupId == ADVENTURE_LOG_GROUP || groupId == ADVENTURE_LOG_NEW_GROUP)
        {
            adventureLogOpen = true;
        }
        else if (groupId == InterfaceID.COLLECTION_LOG)
        {
            // The adventure log is still open when a log opened from it loads; its close event follows
            collectionLogOpen = true;
            collectionLogReadOnly = adventureLogOpen;
            clogItemScriptSeenThisOpen = false;
            collectionLogSearchTriggeredThisOpen = false;
            log.debug("Collection log opened{}", collectionLogReadOnly ? " from an adventure log, ignoring its contents" : "");
        }
    }

    @Subscribe
    public void onWidgetClosed(WidgetClosed event)
    {
        int groupId = event.getGroupId();
        if (groupId == ADVENTURE_LOG_GROUP || groupId == ADVENTURE_LOG_NEW_GROUP)
        {
            adventureLogOpen = false;
        }
        else if (groupId == InterfaceID.COLLECTION_LOG)
        {
            // The item script never fired at all, so syncCollectionLogWhenQuiet was never scheduled
            // and syncCollectionLog's own log line never ran either.
            if (!collectionLogReadOnly && !clogItemScriptSeenThisOpen)
            {
                log.warn("Collection log closed without the client reporting any items - sync did not run");
            }
            collectionLogOpen = false;
            collectionLogReadOnly = false;
            log.debug("Collection log closed");
        }
    }

    @Subscribe
    public void onScriptPreFired(ScriptPreFired event)
    {
        // Native notification popup open/hold animation scripts - drives the unlock popup timing
        int scriptId = event.getScriptId();
        if (scriptId == ScriptID.NOTIFICATION_START || scriptId == ScriptID.NOTIFICATION_DELAY)
        {
            if (scriptId == ScriptID.NOTIFICATION_DELAY)
            {
                forgetNotification();
            }
            else
            {
                readNotification();
            }
            popupOverlay.onNotificationScript(scriptId);
        }
        else if (scriptId == COLLECTION_LOG_ITEM_SCRIPT)
        {
            clogItemScriptSeenThisOpen = true;
            // Deliberately not gated on collectionLogOpen - this script can fire after the widget
            // has already closed, and its own firing is signal enough that a log is being read.
            if (isOwnCollectionLogEligible())
            {
                // Args: [script id, item id, quantity, ...]. The whole log arrives as a burst of
                // chunks within a tick or two of opening, so collect it and process once it goes quiet.
                Object[] args = event.getScriptEvent().getArguments();
                if (args.length > 1 && args[1] instanceof Integer)
                {
                    pendingClogSync.add((Integer) args[1]);
                }
                if (lastClogItemTick < 0)
                {
                    clientThread.invokeLater(this::syncCollectionLogWhenQuiet);
                }
                lastClogItemTick = client.getTickCount();
            }
        }
    }

    @Subscribe
    public void onScriptPostFired(ScriptPostFired event)
    {
        // Opening the collection log alone doesn't make the client request every item's obtained
        // state - toggling its own Search feature does, so trigger that automatically here rather
        // than requiring the player to do it manually.
        if (event.getScriptId() == COLLECTION_LOG_SETUP_SCRIPT && !collectionLogSearchTriggeredThisOpen
            && isOwnCollectionLogEligible())
        {
            // Toggling Search re-fires this same script - latch first so it can't repeat forever.
            collectionLogSearchTriggeredThisOpen = true;
            clientThread.invokeLater(() ->
            {
                int searchToggle = net.runelite.api.gameval.InterfaceID.Collection.SEARCH_TOGGLE;
                client.menuAction(-1, searchToggle, MenuAction.CC_OP, 1, -1, "Search", null);
                client.runScript(COLLECTION_LOG_INIT_SCRIPT);
            });
        }
    }

    /**
     * Re-run each client cycle until the burst has been quiet for two game ticks. Returns true
     * to stop. Logging out mid-burst stops the tick counter, so give up rather than spin.
     */
    private boolean syncCollectionLogWhenQuiet()
    {
        if (client.getGameState() != GameState.LOGGED_IN)
        {
            if (!pendingClogSync.isEmpty())
            {
                log.warn("Collection log sync abandoned - no longer logged in with {} item(s) pending", pendingClogSync.size());
            }
            pendingClogSync.clear();
            lastClogItemTick = -1;
            return true;
        }

        if (client.getTickCount() < lastClogItemTick + 2)
        {
            return false;
        }

        lastClogItemTick = -1;
        syncCollectionLog();
        return true;
    }

    @Subscribe
    public void onChatMessage(ChatMessage event)
    {
        // Handle game messages for collection log unlocks
        if (event.getType() == ChatMessageType.GAMEMESSAGE)
        {
            unlockFromNotification(CollectionLogNotification.parseChatItemName(event.getMessage()));
            return;
        }

        // Handle chat messages to add icon to local player's messages
        if (!config.showChatIcon() || chatIconOffset == -1)
        {
            return;
        }

        // Only process player chat types
        ChatMessageType type = event.getType();
        if (type != ChatMessageType.PUBLICCHAT &&
            type != ChatMessageType.MODCHAT &&
            type != ChatMessageType.CLAN_CHAT &&
            type != ChatMessageType.CLAN_GUEST_CHAT &&
            type != ChatMessageType.FRIENDSCHAT &&
            type != ChatMessageType.PRIVATECHAT &&
            type != ChatMessageType.MODPRIVATECHAT)
        {
            return;
        }

        // Check if this message is from the local player
        Player localPlayer = client.getLocalPlayer();
        if (localPlayer == null || localPlayer.getName() == null)
        {
            return;
        }

        String messageName = Text.removeTags(event.getName());
        if (!localPlayer.getName().equals(messageName))
        {
            return;
        }

        // Add icon to the message
        String name = event.getName();
        // Don't add icon if name already has tags (ironman icon, etc.)
        if (!name.equals(Text.removeTags(name)))
        {
            return;
        }

        final MessageNode messageNode = event.getMessageNode();
        messageNode.setName("<img=" + chatIconOffset + ">" + name);
    }

    /**
     * Unlocks the item a native collection log popup names. Its text is set before NOTIFICATION_START
     * first runs, and that script reruns on every step of the open animation, so each popup's text is
     * read once; a popup that replaces it mid-animation has different text and is read too.
     */
    private void readNotification()
    {
        if (!unlocksLoaded || !isStandardWorld())
        {
            return;
        }

        String title = client.getVarcStrValue(VarClientID.NOTIFICATION_TITLE);
        String main = client.getVarcStrValue(VarClientID.NOTIFICATION_MAIN);
        if (Objects.equals(title, lastNotificationTitle) && Objects.equals(main, lastNotificationMain))
        {
            return;
        }
        lastNotificationTitle = title;
        lastNotificationMain = main;
        unlockFromNotification(CollectionLogNotification.parsePopupItemName(title, main));
    }

    private void forgetNotification()
    {
        lastNotificationTitle = null;
        lastNotificationMain = null;
    }

    /**
     * Unlocks the item the game announced in chat or a popup (null if the notice was not about a
     * collection log item). With both notices on, the second finds it already unlocked.
     */
    private void unlockFromNotification(String itemName)
    {
        if (itemName == null || !unlocksLoaded || !isStandardWorld())
        {
            return;
        }

        Integer itemId = clogIndex.findByName(itemName);
        if (itemId != null)
        {
            unlockItem(itemId, false);
        }
        else
        {
            log.warn("Could not find item ID for unlocked item: {}", itemName);
        }
    }

    /**
     * Tells the player once per session when the game announces new collection log items neither in
     * chat nor in a popup, as their unlocks then wait for the Collection Log to be opened. Must be
     * called on the client thread.
     */
    private void warnIfNotificationsOff()
    {
        if (warnedNotificationsOff || !unlocksLoaded || !isStandardWorld()
            || !CollectionLogNotification.isNotificationsDisabled(client.getVarbitValue(VarbitID.OPTION_COLLECTION_NEW_ITEM)))
        {
            return;
        }
        warnedNotificationsOff = true;
        sendClogmanMessage("Turn on \"Collection log - New addition notification\" or \"New addition popup\" in the game's "
            + "settings to unlock new items as you get them, without opening your Collection Log.");
    }

    /**
     * Applies the obtained items the collection log reported when it was opened. Only ever adds
     * unlocks: anything the log doesn't show stays as it is, so a manual lock or a partial burst
     * can't remove a confirmed unlock.
     */
    private void syncCollectionLog()
    {
        Set<Integer> reported = new HashSet<>(pendingClogSync);
        pendingClogSync.clear();

        // The log is the source of truth, but only when we're sure we saw all of it: it must
        // still be open (closing it cuts the burst short) and the burst must cover at least
        // as many items as the game's own obtained count. Otherwise only ever add.
        int gameCount = client.getVarpValue(VarPlayerID.COLLECTION_COUNT);
        boolean complete = collectionLogOpen && gameCount > 0 && reported.size() >= gameCount;

        Set<Integer> obtained = new HashSet<>();
        List<Integer> unmapped = new ArrayList<>();
        for (Integer reportedId : reported)
        {
            Integer itemId = clogIndex.findById(reportedId);
            if (itemId != null)
            {
                obtained.add(itemId);
            }
            else
            {
                unmapped.add(reportedId);
            }
        }
        if (!unmapped.isEmpty())
        {
            log.warn("Collection log sync: {} reported item ID(s) not in clog_restrictions.json: {}", unmapped.size(), unmapped);
        }

        List<String> newUnlocks = new ArrayList<>();
        int confirmedManual = 0;
        int skippedLocked = 0;
        List<String> nowManual = new ArrayList<>();

        for (Integer itemId : obtained)
        {
            if (manuallyRemoved.contains(itemId))
            {
                skippedLocked++;
                continue;
            }

            ClogItem item = requireClogItem(itemId);
            if (item == null)
            {
                continue;
            }

            if (unlockedClogItems.add(itemId))
            {
                newUnlocks.add(item.name);
            }

            // A manual unlock the log now confirms is a real unlock
            if (manuallyAdded.remove(itemId))
            {
                confirmedManual++;
            }
        }

        // Anything unlocked that the (complete) log doesn't show is a manual unlock; keep it, but classify it as one
        if (complete)
        {
            for (Integer itemId : unlockedClogItems)
            {
                if (obtained.contains(itemId))
                {
                    continue;
                }
                ClogItem item = requireClogItem(itemId);
                if (item == null)
                {
                    continue;
                }
                if (manuallyAdded.add(itemId))
                {
                    nowManual.add(item.name);
                }
            }
        }

        logSyncDiagnostics(reported.size(), gameCount, complete, unmapped, skippedLocked);

        if (newUnlocks.isEmpty() && confirmedManual == 0 && nowManual.isEmpty())
        {
            return;
        }

        log.info("Collection log sync: {} new unlocks {}, {} manual unlocks confirmed, {} reclassified as manual {} ({} items reported, game count {}, complete: {}, total unlocked: {})",
            newUnlocks.size(), newUnlocks.size() <= 20 ? newUnlocks : "(first sync)", confirmedManual,
            nowManual.size(), nowManual, reported.size(), gameCount, complete, unlockedClogItems.size());

        saveUnlockedItems();
        recalculateAvailableItems();

        if (!newUnlocks.isEmpty())
        {
            sendSyncMessage(newUnlocks.size());
        }

        refreshPanel();
    }

    /**
     * Looks up a clog item by its primary ID, warning once if it isn't one - callers should
     * always have a valid ID here, but saved/imported state can go stale as the data updates.
     */
    private ClogItem requireClogItem(int itemId)
    {
        ClogItem item = clogIndex.items.get(itemId);
        if (item == null)
        {
            log.warn("Collection log sync: item ID {} has no clog_restrictions.json entry", itemId);
        }
        return item;
    }

    /**
     * Logs what a sync actually saw: how many items were reported, how many were recognised, and
     * whether the whole log was seen.
     */
    private void logSyncDiagnostics(int reportedCount, int gameCount, boolean complete,
                                      List<Integer> unmapped, int skippedLocked)
    {
        log.debug("Collection log sync: {} items reported, {} mapped, {} unmapped, {} skipped (manually locked), "
                + "game count {}, complete: {}",
            reportedCount, reportedCount - unmapped.size(), unmapped.size(), skippedLocked, gameCount, complete);
    }

    boolean isStandardWorld()
    {
        return Collections.disjoint(client.getWorldType(), NON_STANDARD_WORLDS);
    }

    // Whether the currently open collection log is the player's own, on a world where it should
    // be tracked at all - shared by both the item-capture and Search-toggle triggers.
    private boolean isOwnCollectionLogEligible()
    {
        return !collectionLogReadOnly && isStandardWorld();
    }

    private void sendSyncMessage(int count)
    {
        String message = new ChatMessageBuilder()
            .append(ChatColorType.HIGHLIGHT)
            .append("Clogman: ")
            .append(ChatColorType.NORMAL)
            .append("Synced " + count + " new items from your collection log.")
            .build();

        chatMessageManager.queue(QueuedMessage.builder()
            .type(ChatMessageType.CONSOLE)
            .runeLiteFormattedMessage(message)
            .build());
    }

    /**
     * Returns the number of unlocked collection log items
     */
    public int getUnlockedCount()
    {
        return unlockedClogItems.size();
    }

    /**
     * Returns a copy of the unlocked collection log item IDs.
     * Returns a defensive copy to prevent ConcurrentModificationException
     * when iterating from EDT while client thread modifies the set.
     */
    public Set<Integer> getUnlockedClogItems()
    {
        return new HashSet<>(unlockedClogItems);
    }

    /**
     * Whether this clog item was actually obtained, as opposed to counting as
     * unlocked through a config exemption or a crafting recipe. Membership test
     * only, so callers rendering a list of rows don't copy the whole set per row.
     */
    public boolean isDirectlyUnlocked(int clogItemId)
    {
        return unlockedClogItems.contains(clogItemId);
    }

    /**
     * Returns the total number of collection log items
     */
    public int getTotalClogItems()
    {
        return clogIndex.items.size();
    }

    /**
     * The collection log items by primary ID. Never changes; replaced when slots are added.
     */
    public Map<Integer, ClogItem> getCollectionLogItems()
    {
        return clogIndex.items;
    }

    /**
     * The derived items. Never changes; replaced along with the collection log items.
     */
    public List<DerivedItem> getDerivedItems()
    {
        return clogIndex.derivedItems;
    }

    /**
     * Whether a collection log item has this ID, so any derived item listing it doesn't count.
     */
    public boolean isClogItemId(int itemId)
    {
        return clogIndex.findById(itemId) != null;
    }

    // === DATA CLASSES ===

    /**
     * The contents of clog_restrictions.json, as described in docs/BLOCKING_RULES.md.
     */
    public static class RestrictionData
    {
        public static final int SCHEMA_VERSION = 2;

        public int schemaVersion;
        public int revision;  // 0 for the bootstrap copy, then assigned by the data branch publisher
        public String generated;
        public Map<Integer, ClogItem> collectionLogItems;
        public List<DerivedItem> derivedItems;

        /**
         * Reads the data, rejecting anything not in this schema version.
         */
        static RestrictionData parse(Gson gson, Reader reader)
        {
            RestrictionData data = gson.fromJson(reader, RestrictionData.class);
            if (data == null)
            {
                throw new JsonParseException("No restriction data");
            }
            if (data.schemaVersion != SCHEMA_VERSION)
            {
                throw new JsonParseException("Unsupported restriction data schema version " + data.schemaVersion);
            }
            if (data.collectionLogItems == null || data.derivedItems == null)
            {
                throw new JsonParseException("Restriction data is missing collectionLogItems or derivedItems");
            }
            return data;
        }
    }

    /**
     * Unlock state as written to and read from an export file. Only item data, no account details.
     */
    public static class Export
    {
        public static final int FORMAT_VERSION = 1;

        public int formatVersion;
        public Map<Integer, String> unlocks;        // Real collection log unlocks
        public Map<Integer, String> manualUnlocks;
        public Map<Integer, String> manualLocks;

        void write(Gson gson, Filepath file) throws IOException
        {
            file.write(gson.newBuilder().setPrettyPrinting().create().toJson(this));
        }

        static Export read(Gson gson, Filepath file) throws IOException
        {
            Export export;
            try (Reader reader = file.openReader())
            {
                export = gson.fromJson(reader, Export.class);
            }
            catch (JsonParseException e)
            {
                throw new IOException("Not a valid Clogman export file.", e);
            }

            if (export == null || export.formatVersion < 1)
            {
                throw new IOException("Not a Clogman export file.");
            }
            if (export.formatVersion > Export.FORMAT_VERSION)
            {
                throw new IOException("This file was made by a newer version of Clogman Mode. Please update the plugin.");
            }

            if (export.unlocks == null)
            {
                export.unlocks = Collections.emptyMap();
            }
            if (export.manualUnlocks == null)
            {
                export.manualUnlocks = Collections.emptyMap();
            }
            if (export.manualLocks == null)
            {
                export.manualLocks = Collections.emptyMap();
            }
            return export;
        }
    }

    /**
     * What an import would change here: the primary clog IDs to unlock or lock, plus counts of
     * what was ignored.
     */
    public static class ImportSummary
    {
        public final Set<Integer> clogUnlocks = new LinkedHashSet<>();
        public final Set<Integer> manualUnlocks = new LinkedHashSet<>();
        public final Set<Integer> locks = new LinkedHashSet<>();
        public int unknown;        // IDs not in the clog data
        public int skippedLocked;  // Unlocks skipped because the item is locked here
    }

    public static class ClogItem
    {
        public String name;
        public List<String> tabs;
        @SerializedName("all_ids")
        public List<Integer> allIds;  // All variant IDs for this clog item (e.g., new/used states)
        @SerializedName("craftable_from")
        public List<List<Integer>> craftableFrom;  // Optional: recipes to craft this from other clog items
        @SerializedName("shop_buyable")
        public boolean shopBuyable;  // Optional: some shop stocks this item

        /**
         * Get all valid item IDs for this clog item.
         */
        public List<Integer> getAllIds()
        {
            return allIds != null ? allIds : java.util.Collections.emptyList();
        }

        /**
         * Get crafting recipes from other clog items (if any).
         * Outer list: OR (any recipe works), Inner list: AND (all deps needed)
         */
        public List<List<Integer>> getCraftableFrom()
        {
            return craftableFrom != null ? craftableFrom : java.util.Collections.emptyList();
        }

        /**
         * Whether some shop stocks this item, which generally does not credit
         * the collection log. Which shop and what it charges is left to the
         * wiki - the plugin only needs to know a shop route exists.
         */
        public boolean isShopBuyable()
        {
            return shopBuyable;
        }
    }

    public static class DerivedItem
    {
        public String name;
        @SerializedName("item_ids")
        public List<Integer> itemIds;  // All valid item IDs for this derived item
        @SerializedName("clog_dependencies")
        public List<List<Integer>> clogDependencies;  // Outer list: OR, Inner list: AND)
        @SerializedName("clog_dependencies_drop_free")
        public List<List<Integer>> clogDependenciesDropFree;  // Optional: deps when drop-obtainable items count as free
        @SerializedName("drop_obtainable")
        public boolean dropObtainable;  // Optional: this item drops directly from something

        /**
         * Get all valid item IDs for this derived item.
         */
        public List<Integer> getAllItemIds()
        {
            return itemIds != null ? itemIds : java.util.Collections.emptyList();
        }

        /**
         * Get clog dependency sets
         * Returns empty list if no dependencies.
         */
        public List<List<Integer>> getClogDependencies()
        {
            return clogDependencies != null ? clogDependencies : java.util.Collections.emptyList();
        }

        /**
         * Whether this item drops directly from a monster or reward, rather
         * than only being craftable.
         */
        public boolean isDropObtainable()
        {
            return dropObtainable;
        }

        /**
         * Get the dependency sets that apply under the current drop setting.
         *
         * The generated data ships two answers because the plugin has no recipe
         * graph of its own: it can't work out that freeing Splitbark body also
         * frees Bloodbark body. An absent drop-free list means the answer is
         * unchanged; an empty one means the item is unrestricted.
         *
         * Returns empty list if the item is unrestricted.
         */
        public List<List<Integer>> getEffectiveDependencies(boolean dropsAreFree)
        {
            if (dropsAreFree && clogDependenciesDropFree != null)
            {
                return clogDependenciesDropFree;
            }
            return getClogDependencies();
        }
    }
}
