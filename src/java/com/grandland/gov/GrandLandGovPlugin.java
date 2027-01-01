package com.grandland.gov;

import net.milkbowl.vault.economy.Economy;
import net.milkbowl.vault.economy.EconomyResponse;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class GrandLandGovPlugin extends JavaPlugin implements CommandExecutor, TabCompleter, Listener {

    private static final DecimalFormat MONEY_FMT = new DecimalFormat("0.00", DecimalFormatSymbols.getInstance(Locale.US));
    private static final long DAY_MS = 86_400_000L;
    private static final long HOUR_MS = 3_600_000L;

    // Config
    private int termDays = 14;
    private int votingDays = 2;
    private int maxConsecutiveTerms = 2;
    private int councilSeats = 3;
    private double filingFee = 5000.0;
    private double startingFund = 25000.0;
    private double publicWorksMax = 50000.0;
    private int recallMinSignatures = 3;
    private double recallPctThreshold = 50.0;
    private int policyCooldownHours = 48;
    private int quarrySiteCooldownHours = 6;
    private int decreeCooldownHours = 6;
    private boolean decreeLoginEnabled = true;
    private double maxBountyReward = 5000.0;
    private double bountyMinReserve = 5000.0;
    private int bountyCooldownHours = 24;
    private double fleaFeeMin = 3.0, fleaFeeMax = 7.0, fleaFeeDefault = 5.0;
    private double upkeepMin = 5.0, upkeepMax = 400.0, upkeepDefault = 250.0;
    private double quarryRatioMin = 0.55, quarryRatioMax = 0.65, quarryRatioDefault = 0.60;
    private double savingsInterestMin = 0.00, savingsInterestMax = 0.03, savingsInterestDefault = 0.02;
    private double vaultFeeMin = 0.15, vaultFeeMax = 0.40, vaultFeeDefault = 0.25;
    private double vaultThresholdMin = 150000.0, vaultThresholdMax = 400000.0, vaultThresholdDefault = 250000.0;
    private double checkingMultMin = 0.75, checkingMultMax = 1.50, checkingMultDefault = 1.00;
    private List<String> stimulusJobs = new ArrayList<>();
    private List<String> priorityMaterials = new ArrayList<>();
    private String currency = "⛃";

    // Files & scheduler
    private File dataFile;
    private File eventsFile;
    private BukkitTask scheduleTask;

    // Persisted state
    private String phase = "GOVERNING"; // GOVERNING | VOTING
    private int termNumber = 0;
    private long termEndsAtMs = 0L;
    private long votingEndsAtMs = 0L;
    private UUID governorUuid = null;
    private String governorName = "";
    private int consecutiveTerms = 0;
    private final List<CouncilSeat> council = new ArrayList<>();
    private final Map<UUID, Candidate> candidates = new LinkedHashMap<>();
    private final Map<UUID, UUID> votes = new HashMap<>(); // voterUuid -> candidateUuid
    private int lastElectionVoterCount = 0;
    private final Set<UUID> recallSignatures = new LinkedHashSet<>();
    private double publicWorksFund = 0.0;

    // Active policies
    private double fleaListingFeePct = 5.0;
    private double companyDailyUpkeep = 250.0;
    private double quarryFleaRatio = 0.60;
    private double savingsInterestPct = 0.02;
    private double vaultFeePct = 0.25;
    private double vaultThreshold = 250000.0;
    private double checkingCapMult = 1.00;
    private String stimulusJob = "NONE";
    private String quarryPriority = "NONE";
    private String quarrySite = "OVERWORLD";
    private final Map<String, Long> lastPolicyChangeAtMs = new HashMap<>();

    // Bounties & decrees
    private int nextBountyId = 1;
    private int nextDecreeId = 1;
    private long lastDecreeAtMs = 0L;
    private long lastBountyAtMs = 0L;
    private final Map<Integer, Bounty> bounties = new LinkedHashMap<>();
    private final List<Decree> decrees = new ArrayList<>();

    private static final class CouncilSeat {
        final UUID uuid;
        final String name;
        final int votes;
        CouncilSeat(UUID uuid, String name, int votes) {
            this.uuid = uuid;
            this.name = name;
            this.votes = votes;
        }
    }

    private static final class Candidate {
        final UUID uuid;
        final String name;
        final String platform;
        final long filedAtMs;
        Candidate(UUID uuid, String name, String platform, long filedAtMs) {
            this.uuid = uuid;
            this.name = name;
            this.platform = platform;
            this.filedAtMs = filedAtMs;
        }
    }

    private static final class Bounty {
        final int id;
        final String title;
        final double reward;
        final String createdBy;
        final long createdAtMs;
        String status; // OPEN | AWARDED | CANCELLED
        String awardedTo;
        long completedAtMs;
        Bounty(int id, String title, double reward, String createdBy, long createdAtMs, String status, String awardedTo, long completedAtMs) {
            this.id = id;
            this.title = title;
            this.reward = reward;
            this.createdBy = createdBy;
            this.createdAtMs = createdAtMs;
            this.status = status;
            this.awardedTo = awardedTo;
            this.completedAtMs = completedAtMs;
        }
    }

    private static final class Decree {
        final int id;
        final String author;
        final String text;
        final long createdAtMs;
        Decree(int id, String author, String text, long createdAtMs) {
            this.id = id;
            this.author = author;
            this.text = text;
            this.createdAtMs = createdAtMs;
        }
    }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        this.dataFile = new File(getDataFolder(), "gov.yml");
        this.eventsFile = new File(getDataFolder(), "events.jsonl");

        loadSettings();
        loadState();

        if (getCommand("gov") != null) {
            getCommand("gov").setExecutor(this);
            getCommand("gov").setTabCompleter(this);
        }
        Bukkit.getPluginManager().registerEvents(this, this);
        // Check every 5 minutes (6000 ticks) for election / term transitions
        this.scheduleTask = Bukkit.getScheduler().runTaskTimer(this, this::tickSchedule, 1200L, 6000L);
        if (governorUuid != null) {
            final UUID activeGov = governorUuid;
            Bukkit.getScheduler().runTaskLater(this, () -> syncGovernorBadge(null, activeGov), 40L);
        }
        getLogger().info("GrandLandGov v" + getDescription().getVersion() + " enabled (phase=" + phase + ", term=" + termNumber + ").");
    }

    @Override
    public void onDisable() {
        if (scheduleTask != null) {
            scheduleTask.cancel();
            scheduleTask = null;
        }
        saveState();
    }

    private void loadSettings() {
        reloadConfig();
        termDays = Math.max(1, getConfig().getInt("term-days", 14));
        votingDays = Math.max(1, getConfig().getInt("voting-days", 2));
        maxConsecutiveTerms = Math.max(1, getConfig().getInt("max-consecutive-terms", 2));
        councilSeats = Math.max(0, getConfig().getInt("council-seats", 3));
        filingFee = Math.max(0.0, getConfig().getDouble("filing-fee", 5000.0));
        startingFund = Math.max(0.0, getConfig().getDouble("starting-public-works-fund", 25000.0));
        publicWorksMax = Math.max(0.0, getConfig().getDouble("public-works-max", 50000.0));
        recallMinSignatures = Math.max(1, getConfig().getInt("recall-min-signatures", 3));
        recallPctThreshold = Math.max(1.0, Math.min(100.0, getConfig().getDouble("recall-pct-threshold", 50.0)));
        policyCooldownHours = Math.max(0, getConfig().getInt("policy-cooldown-hours", 48));
        quarrySiteCooldownHours = Math.max(0, getConfig().getInt("quarry-site-cooldown-hours", 6));
        decreeCooldownHours = Math.max(0, getConfig().getInt("decree-cooldown-hours", 6));
        decreeLoginEnabled = getConfig().getBoolean("decree-login-enabled", true);
        maxBountyReward = Math.max(0.0, getConfig().getDouble("max-bounty-reward", 5000.0));
        bountyMinReserve = Math.max(0.0, getConfig().getDouble("bounty-min-reserve", 5000.0));
        bountyCooldownHours = Math.max(0, getConfig().getInt("bounty-cooldown-hours", 24));

        fleaFeeMin = getConfig().getDouble("flea-fee-min", 3.0);
        fleaFeeMax = getConfig().getDouble("flea-fee-max", 7.0);
        fleaFeeDefault = getConfig().getDouble("flea-fee-default", 5.0);
        upkeepMin = getConfig().getDouble("upkeep-min", 5.0);
        upkeepMax = getConfig().getDouble("upkeep-max", 400.0);
        upkeepDefault = getConfig().getDouble("upkeep-default", 250.0);
        quarryRatioMin = getConfig().getDouble("quarry-ratio-min", 0.55);
        quarryRatioMax = getConfig().getDouble("quarry-ratio-max", 0.65);
        quarryRatioDefault = getConfig().getDouble("quarry-ratio-default", 0.60);
        savingsInterestMin = getConfig().getDouble("savings-interest-min", 0.00);
        savingsInterestMax = getConfig().getDouble("savings-interest-max", 0.03);
        savingsInterestDefault = getConfig().getDouble("savings-interest-default", 0.02);
        vaultFeeMin = getConfig().getDouble("vault-fee-min", 0.15);
        vaultFeeMax = getConfig().getDouble("vault-fee-max", 0.40);
        vaultFeeDefault = getConfig().getDouble("vault-fee-default", 0.25);
        vaultThresholdMin = getConfig().getDouble("vault-threshold-min", 150000.0);
        vaultThresholdMax = getConfig().getDouble("vault-threshold-max", 400000.0);
        vaultThresholdDefault = getConfig().getDouble("vault-threshold-default", 250000.0);
        checkingMultMin = getConfig().getDouble("checking-mult-min", 0.75);
        checkingMultMax = getConfig().getDouble("checking-mult-max", 1.50);
        checkingMultDefault = getConfig().getDouble("checking-mult-default", 1.00);
        stimulusJobs = new ArrayList<>(getConfig().getStringList("stimulus-jobs"));
        if (stimulusJobs.isEmpty()) {
            stimulusJobs = Arrays.asList("Miner", "Woodcutter", "Farmer", "Hunter", "Builder", "Fisherman", "Digger", "Crafter", "Enchanter", "Brewer");
        }
        priorityMaterials = new ArrayList<>(getConfig().getStringList("priority-materials"));
        if (priorityMaterials.isEmpty()) {
            priorityMaterials = Arrays.asList("RAW_IRON", "COAL", "RAW_COPPER", "RAW_GOLD", "DIAMOND", "REDSTONE", "LAPIS_LAZULI", "OAK_LOG", "SPRUCE_LOG", "BIRCH_LOG", "DARK_OAK_LOG", "SAND", "GRAVEL", "CLAY_BALL", "COBBLED_DEEPSLATE", "COBBLESTONE", "QUARTZ", "LEATHER", "SUGAR_CANE", "PUMPKIN");
        }
        currency = getConfig().getString("currency-symbol", "⛃");
    }

    private void loadState() {
        if (!dataFile.exists()) {
            phase = "GOVERNING";
            termNumber = 0;
            termEndsAtMs = System.currentTimeMillis() + termDays * DAY_MS;
            votingEndsAtMs = 0L;
            governorUuid = null;
            governorName = "";
            consecutiveTerms = 0;
            publicWorksFund = round2(startingFund);
            fleaListingFeePct = fleaFeeDefault;
            companyDailyUpkeep = upkeepDefault;
            quarryFleaRatio = quarryRatioDefault;
            savingsInterestPct = savingsInterestDefault;
            vaultFeePct = vaultFeeDefault;
            vaultThreshold = vaultThresholdDefault;
            checkingCapMult = checkingMultDefault;
            stimulusJob = "NONE";
            saveState();
            return;
        }
        YamlConfiguration yml = YamlConfiguration.loadConfiguration(dataFile);
        phase = yml.getString("phase", "GOVERNING").toUpperCase(Locale.ROOT);
        if (!phase.equals("VOTING")) phase = "GOVERNING";
        termNumber = Math.max(0, yml.getInt("term-number", 0));
        termEndsAtMs = yml.getLong("term-ends-at", System.currentTimeMillis() + termDays * DAY_MS);
        votingEndsAtMs = yml.getLong("voting-ends-at", 0L);

        String govUidStr = yml.getString("governor-uuid", "");
        try { governorUuid = govUidStr != null && !govUidStr.isBlank() ? UUID.fromString(govUidStr) : null; }
        catch (IllegalArgumentException e) { governorUuid = null; }
        governorName = yml.getString("governor-name", "");
        consecutiveTerms = Math.max(0, yml.getInt("consecutive-terms", 0));
        lastElectionVoterCount = Math.max(0, yml.getInt("last-election-voter-count", 0));
        publicWorksFund = round2(Math.max(0.0, yml.getDouble("public-works-fund", startingFund)));

        council.clear();
        for (Map<?, ?> m : yml.getMapList("council")) {
            try {
                UUID u = UUID.fromString(String.valueOf(m.get("uuid")));
                String n = String.valueOf(m.get("name"));
                int v = m.get("votes") instanceof Number num ? num.intValue() : 0;
                council.add(new CouncilSeat(u, n, v));
            } catch (Throwable ignored) {}
        }

        candidates.clear();
        ConfigurationSection cSec = yml.getConfigurationSection("candidates");
        if (cSec != null) {
            for (String key : cSec.getKeys(false)) {
                try {
                    UUID u = UUID.fromString(key);
                    String n = cSec.getString(key + ".name", "Candidate");
                    String plat = cSec.getString(key + ".platform", "");
                    long ft = cSec.getLong(key + ".filed-at", System.currentTimeMillis());
                    candidates.put(u, new Candidate(u, n, plat, ft));
                } catch (Throwable ignored) {}
            }
        }

        votes.clear();
        ConfigurationSection vSec = yml.getConfigurationSection("votes");
        if (vSec != null) {
            for (String key : vSec.getKeys(false)) {
                try {
                    UUID voter = UUID.fromString(key);
                    UUID target = UUID.fromString(vSec.getString(key, ""));
                    votes.put(voter, target);
                } catch (Throwable ignored) {}
            }
        }

        recallSignatures.clear();
        for (String s : yml.getStringList("recall-signatures")) {
            try { recallSignatures.add(UUID.fromString(s)); } catch (Throwable ignored) {}
        }

        fleaListingFeePct = yml.getDouble("policies.flea-fee-pct", fleaFeeDefault);
        companyDailyUpkeep = yml.getDouble("policies.company-daily-upkeep", upkeepDefault);
        quarryFleaRatio = yml.getDouble("policies.quarry-flea-ratio", quarryRatioDefault);
        savingsInterestPct = yml.getDouble("policies.savings-interest-pct", savingsInterestDefault);
        vaultFeePct = yml.getDouble("policies.vault-fee-pct", vaultFeeDefault);
        vaultThreshold = yml.getDouble("policies.vault-threshold", vaultThresholdDefault);
        checkingCapMult = yml.getDouble("policies.checking-cap-mult", checkingMultDefault);
        stimulusJob = yml.getString("policies.stimulus-job", "NONE");
        quarryPriority = yml.getString("policies.quarry-priority", "NONE").toUpperCase(Locale.ROOT);
        quarrySite = yml.getString("policies.quarry-site", "OVERWORLD").toUpperCase(Locale.ROOT);
        lastPolicyChangeAtMs.clear();
        ConfigurationSection lpSec = yml.getConfigurationSection("policies.last-changed");
        if (lpSec != null) {
            for (String k : lpSec.getKeys(false)) {
                lastPolicyChangeAtMs.put(k, lpSec.getLong(k, 0L));
            }
        }

        bounties.clear();
        nextBountyId = Math.max(1, yml.getInt("next-bounty-id", 1));
        lastBountyAtMs = yml.getLong("last-bounty-at", 0L);
        ConfigurationSection bSec = yml.getConfigurationSection("bounties");
        if (bSec != null) {
            for (String idStr : bSec.getKeys(false)) {
                try {
                    int id = Integer.parseInt(idStr);
                    if (id >= nextBountyId) nextBountyId = id + 1;
                    bounties.put(id, new Bounty(
                        id,
                        bSec.getString(idStr + ".title", "Bounty"),
                        round2(bSec.getDouble(idStr + ".reward", 0.0)),
                        bSec.getString(idStr + ".created-by", "The State"),
                        bSec.getLong(idStr + ".created-at", 0L),
                        bSec.getString(idStr + ".status", "OPEN"),
                        bSec.getString(idStr + ".awarded-to", ""),
                        bSec.getLong(idStr + ".completed-at", 0L)
                    ));
                } catch (Throwable ignored) {}
            }
        }

        decrees.clear();
        nextDecreeId = Math.max(1, yml.getInt("next-decree-id", 1));
        lastDecreeAtMs = yml.getLong("last-decree-at", 0L);
        for (Map<?, ?> m : yml.getMapList("decrees")) {
            int id = m.get("id") instanceof Number num ? num.intValue() : nextDecreeId++;
            if (id >= nextDecreeId) nextDecreeId = id + 1;
            String auth = m.get("author") != null ? String.valueOf(m.get("author")) : "Governor";
            String txt = m.get("text") != null ? String.valueOf(m.get("text")) : "";
            long ts = m.get("created-at") instanceof Number num ? num.longValue() : 0L;
            if (!txt.isBlank()) decrees.add(new Decree(id, auth, txt, ts));
        }
    }

    private void saveState() {
        YamlConfiguration yml = new YamlConfiguration();
        yml.set("phase", phase);
        yml.set("term-number", termNumber);
        yml.set("term-ends-at", termEndsAtMs);
        yml.set("voting-ends-at", votingEndsAtMs);
        yml.set("governor-uuid", governorUuid != null ? governorUuid.toString() : "");
        yml.set("governor-name", governorName == null ? "" : governorName);
        yml.set("consecutive-terms", consecutiveTerms);
        yml.set("last-election-voter-count", lastElectionVoterCount);
        yml.set("public-works-fund", round2(publicWorksFund));

        List<Map<String, Object>> councilSer = new ArrayList<>();
        for (CouncilSeat cs : council) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("uuid", cs.uuid.toString());
            m.put("name", cs.name);
            m.put("votes", cs.votes);
            councilSer.add(m);
        }
        yml.set("council", councilSer);

        for (Candidate c : candidates.values()) {
            String base = "candidates." + c.uuid;
            yml.set(base + ".name", c.name);
            yml.set(base + ".platform", c.platform);
            yml.set(base + ".filed-at", c.filedAtMs);
        }

        for (Map.Entry<UUID, UUID> e : votes.entrySet()) {
            yml.set("votes." + e.getKey(), e.getValue().toString());
        }

        List<String> sigs = new ArrayList<>();
        for (UUID u : recallSignatures) sigs.add(u.toString());
        yml.set("recall-signatures", sigs);

        yml.set("policies.flea-fee-pct", round2(fleaListingFeePct));
        yml.set("policies.company-daily-upkeep", round2(companyDailyUpkeep));
        yml.set("policies.quarry-flea-ratio", round3(quarryFleaRatio));
        yml.set("policies.savings-interest-pct", round3(savingsInterestPct));
        yml.set("policies.vault-fee-pct", round3(vaultFeePct));
        yml.set("policies.vault-threshold", round2(vaultThreshold));
        yml.set("policies.checking-cap-mult", round2(checkingCapMult));
        yml.set("policies.stimulus-job", stimulusJob);
        yml.set("policies.quarry-priority", quarryPriority);
        yml.set("policies.quarry-site", quarrySite);
        for (Map.Entry<String, Long> e : lastPolicyChangeAtMs.entrySet()) {
            yml.set("policies.last-changed." + e.getKey(), e.getValue());
        }

        yml.set("next-bounty-id", nextBountyId);
        yml.set("last-bounty-at", lastBountyAtMs);
        for (Bounty b : bounties.values()) {
            String base = "bounties." + b.id;
            yml.set(base + ".title", b.title);
            yml.set(base + ".reward", round2(b.reward));
            yml.set(base + ".created-by", b.createdBy);
            yml.set(base + ".created-at", b.createdAtMs);
            yml.set(base + ".status", b.status);
            yml.set(base + ".awarded-to", b.awardedTo == null ? "" : b.awardedTo);
            yml.set(base + ".completed-at", b.completedAtMs);
        }

        yml.set("next-decree-id", nextDecreeId);
        yml.set("last-decree-at", lastDecreeAtMs);
        List<Map<String, Object>> decSer = new ArrayList<>();
        for (Decree d : decrees) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", d.id);
            m.put("author", d.author);
            m.put("text", d.text);
            m.put("created-at", d.createdAtMs);
            decSer.add(m);
        }
        yml.set("decrees", decSer);

        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            yml.save(dataFile);
        } catch (IOException e) {
            getLogger().warning("Failed saving gov.yml: " + e.getMessage());
        }
    }

    private void logEvent(String type, String actor, String detail, double amount) {
        try {
            if (!getDataFolder().exists()) getDataFolder().mkdirs();
            String safeActor = String.valueOf(actor).replace("\\", "").replace("\"", "");
            String safeDetail = String.valueOf(detail).replace("\\", "").replace("\"", "");
            String line = "{\"ts\":" + System.currentTimeMillis()
                + ",\"type\":\"" + type + "\""
                + ",\"actor\":\"" + safeActor + "\""
                + ",\"detail\":\"" + safeDetail + "\""
                + ",\"amount\":" + round2(amount) + "}";
            try (PrintWriter pw = new PrintWriter(new FileWriter(eventsFile, StandardCharsets.UTF_8, true))) {
                pw.println(line);
            }
        } catch (IOException ignored) {}
    }

    /** Public API hook for other Grand Land plugins to route State revenue into the Public Works Fund. */
    public void depositPublicWorks(String source, String detail, double amount) {
        double clean = round2(amount);
        if (!Double.isFinite(clean) || clean <= 0.0) return;
        String src = source != null ? source : "The State";
        String det = detail != null ? detail : "State Revenue";
        double kept = clean;
        double overflow = 0.0;
        if (publicWorksMax > 0.0 && publicWorksFund + clean > publicWorksMax) {
            kept = round2(Math.max(0.0, publicWorksMax - publicWorksFund));
            overflow = round2(clean - kept);
        }
        if (kept > 0.0) {
            publicWorksFund = round2(publicWorksFund + kept);
            saveState();
            logEvent("revenue", src, det, kept);
        }
        if (overflow > 0.0) {
            logEvent("reserve_overflow", src, det + " -> Central Bank Reserve overflow", overflow);
        }
    }

    public double getPublicWorksFund() {
        return publicWorksFund;
    }

    /** Withdraws from the shared State / Public Works Fund (used by State Quarry payroll). Returns false if insufficient. */
    public boolean withdrawPublicWorks(String source, String detail, double amount) {
        double clean = round2(amount);
        if (!Double.isFinite(clean) || clean <= 0.0) return true;
        if (publicWorksFund < clean) return false;
        publicWorksFund = round2(publicWorksFund - clean);
        saveState();
        logEvent("quarry_payroll", source != null ? source : "State Quarry", detail != null ? detail : "Quarry payroll", clean);
        return true;
    }

    private Economy getEconomy() {
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        return rsp != null ? rsp.getProvider() : null;
    }

    private int recallThreshold() {
        int pctNeed = (int) Math.ceil(lastElectionVoterCount * (recallPctThreshold / 100.0));
        return Math.max(recallMinSignatures, pctNeed);
    }

    private void tickSchedule() {
        long now = System.currentTimeMillis();
        if (phase.equals("GOVERNING") && termEndsAtMs > 0L && now >= termEndsAtMs) {
            startElection("Scheduled Term Election");
        } else if (phase.equals("VOTING") && votingEndsAtMs > 0L && now >= votingEndsAtMs) {
            endElection("Scheduled Tally");
        }
    }

    private void startElection(String reason) {
        phase = "VOTING";
        votingEndsAtMs = System.currentTimeMillis() + votingDays * DAY_MS;
        candidates.clear();
        votes.clear();
        recallSignatures.clear();
        saveState();
        logEvent("election_started", "The State", reason, 0.0);
        Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eThe polls are OPEN for &f" + votingDays + " day(s)&e! Run with &a/gov run <platform> &eor vote with &a/gov vote <player> &7(" + reason + ")"));
    }

    private void syncGovernorBadge(UUID prevGov, UUID nextGov) {
        try {
            if (prevGov != null && !prevGov.equals(nextGov)) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + prevGov + " parent remove governor");
            }
            if (nextGov != null) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "lp user " + nextGov + " parent add governor");
            }
        } catch (Throwable t) {
            getLogger().warning("Failed syncing [Gov] LuckPerms suffix badge: " + t.getMessage());
        }
    }

    private void endElection(String actor) {
        UUID prevGov = governorUuid;
        Map<UUID, Integer> tally = new HashMap<>();
        for (UUID candId : candidates.keySet()) tally.put(candId, 0);
        for (UUID votedFor : votes.values()) {
            if (tally.containsKey(votedFor)) tally.merge(votedFor, 1, Integer::sum);
        }

        List<Candidate> ranked = new ArrayList<>(candidates.values());
        ranked.sort((a, b) -> {
            int cmp = Integer.compare(tally.getOrDefault(b.uuid, 0), tally.getOrDefault(a.uuid, 0));
            return cmp != 0 ? cmp : Long.compare(a.filedAtMs, b.filedAtMs);
        });

        phase = "GOVERNING";
        termEndsAtMs = System.currentTimeMillis() + termDays * DAY_MS;
        votingEndsAtMs = 0L;
        lastElectionVoterCount = votes.size();
        recallSignatures.clear();
        council.clear();

        if (!ranked.isEmpty()) {
            Candidate winner = ranked.get(0);
            int winVotes = tally.getOrDefault(winner.uuid, 0);
            if (governorUuid != null && governorUuid.equals(winner.uuid)) {
                consecutiveTerms++;
            } else {
                consecutiveTerms = 1;
            }
            governorUuid = winner.uuid;
            governorName = winner.name;
            termNumber++;
            for (int i = 1; i < ranked.size() && council.size() < councilSeats; i++) {
                Candidate cm = ranked.get(i);
                council.add(new CouncilSeat(cm.uuid, cm.name, tally.getOrDefault(cm.uuid, 0)));
            }
            logEvent("election_ended", winner.name, "Won Term #" + termNumber + " (" + winVotes + " vote(s))", 0.0);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &aTerm #" + termNumber + " begins! &6" + winner.name + " &aelected Governor &7(" + winVotes + " vote(s), " + votes.size() + " ballots cast)."));
        } else {
            governorUuid = null;
            governorName = "";
            consecutiveTerms = 0;
            logEvent("election_ended", actor, "No candidates filed — State remains caretaker", 0.0);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eElection closed with no candidates. The State continues as caretaker."));
        }
        candidates.clear();
        votes.clear();
        syncGovernorBadge(prevGov, governorUuid);
        saveState();
    }

    private String applyPolicy(String dialRaw, String valRaw, String actorName, boolean bypassCooldown) {
        String dial = dialRaw.trim().toLowerCase(Locale.ROOT);
        long now = System.currentTimeMillis();
        int effectiveCooldown = dial.equals("quarry_site") ? quarrySiteCooldownHours : policyCooldownHours;
        if (!bypassCooldown && effectiveCooldown > 0) {
            long last = lastPolicyChangeAtMs.getOrDefault(dial, 0L);
            long remMs = (last + effectiveCooldown * HOUR_MS) - now;
            if (remMs > 0L) {
                long hrs = Math.max(1L, remMs / HOUR_MS);
                return "ERR cooldown_" + hrs + "h";
            }
        }

        if (dial.equals("flea_fee")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round2(Math.max(fleaFeeMin, Math.min(fleaFeeMax, v)));
            fleaListingFeePct = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandFleaMarket", cfg -> {
                cfg.set("listing-fee-percent", fv);
                cfg.set("orders.listing-fee-percent", fv);
            }, "flea reload");
            saveState();
            logEvent("policy", actorName, "Flea & Order Listing Fee -> " + fv + "%", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6/flea & /order listing fee &eto &a" + fv + "%&e."));
            return "OK flea_fee=" + fv + "%";
        }
        if (dial.equals("company_upkeep")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round2(Math.max(upkeepMin, Math.min(upkeepMax, v)));
            companyDailyUpkeep = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandCompanies", cfg -> cfg.set("daily-upkeep-fee", fv), "company reload");
            saveState();
            logEvent("policy", actorName, "Corporate Daily Upkeep -> " + currency + MONEY_FMT.format(fv), fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6Corporate Daily Upkeep &eto &a" + currency + MONEY_FMT.format(fv) + "/day&e."));
            return "OK company_upkeep=" + MONEY_FMT.format(fv);
        }
        if (dial.equals("quarry_ratio")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round3(Math.max(quarryRatioMin, Math.min(quarryRatioMax, v)));
            quarryFleaRatio = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandQuarry", cfg -> cfg.set("state-flea-buy-ratio", fv), "grandlandquarry:quarry reload");
            saveState();
            int pct = (int) Math.round(fv * 100);
            logEvent("policy", actorName, "State Quarry /flea Ratio -> " + pct + "% of /vendor Buy", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6State Quarry /flea price &eto &a" + pct + "% of /vendor Buy&e."));
            return "OK quarry_ratio=" + fv;
        }
        if (dial.equals("savings_interest")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round3(Math.max(savingsInterestMin, Math.min(savingsInterestMax, v)));
            final double dailyRate = Math.round((fv / 100.0) * 1_000_000.0) / 1_000_000.0;
            savingsInterestPct = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandBank", cfg -> cfg.set("active-interest.daily-rate", dailyRate), "bank admin reload");
            saveState();
            logEvent("policy", actorName, "Active Savings Interest -> " + fv + "%/day (cap ⛃100k)", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &aActive Savings Interest &eto &f" + fv + "%/day &7(first ⛃100k; auto-pauses if State Pool dips below target)."));
            return "OK savings_interest=" + fv + "%";
        }
        if (dial.equals("vault_fee")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round3(Math.max(vaultFeeMin, Math.min(vaultFeeMax, v)));
            final double dailyRate = Math.round((fv / 100.0) * 1_000_000.0) / 1_000_000.0;
            vaultFeePct = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandBank", cfg -> cfg.set("hoarder-vault-fee.daily-rate", dailyRate), "bank admin reload");
            updateExternalConfig("GrandLandCompanies", cfg -> cfg.set("idle-treasury-fee-rate", dailyRate), "company reload");
            saveState();
            logEvent("policy", actorName, "Wealth & Treasury Vault Fee -> " + fv + "%/day (linked)", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6Vault Custody Fee &eto &c" + fv + "%/day &7(linked: Savings & Company Idle Treasury)."));
            return "OK vault_fee=" + fv + "%";
        }
        if (dial.equals("vault_threshold")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round2(Math.max(vaultThresholdMin, Math.min(vaultThresholdMax, v)));
            vaultThreshold = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandBank", cfg -> cfg.set("hoarder-vault-fee.threshold", fv), "bank admin reload");
            updateExternalConfig("GrandLandCompanies", cfg -> cfg.set("working-capital-cap", fv), "company reload");
            saveState();
            logEvent("policy", actorName, "Vault Fee Threshold -> " + currency + MONEY_FMT.format(fv) + " (linked)", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6Vault Fee Threshold &eto &e" + currency + MONEY_FMT.format(fv) + " &7(linked: Savings & Company working capital)."));
            return "OK vault_threshold=" + MONEY_FMT.format(fv);
        }
        if (dial.equals("checking_mult")) {
            double v = parseNum(valRaw);
            if (!Double.isFinite(v)) return "ERR bad_number";
            final double fv = round2(Math.max(checkingMultMin, Math.min(checkingMultMax, v)));
            checkingCapMult = fv;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandBank", cfg -> cfg.set("checking-cap-multiplier", fv), "bank admin reload");
            saveState();
            logEvent("policy", actorName, "Checking Cap Multiplier -> " + fv + "×", fv);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6Checking Cap Multiplier &eto &a" + fv + "×&e."));
            return "OK checking_mult=" + fv;
        }
        if (dial.equals("stimulus_job")) {
            String chosen = valRaw.trim();
            if (chosen.equalsIgnoreCase("none") || chosen.equalsIgnoreCase("off")) {
                stimulusJob = "NONE";
                lastPolicyChangeAtMs.put(dial, now);
                saveState();
                logEvent("policy", actorName, "Jobs Stimulus cleared", 0.0);
                Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &ecleared the Weekly Jobs Stimulus."));
                return "OK stimulus_job=NONE";
            }
            String matched = null;
            for (String j : stimulusJobs) {
                if (j.equalsIgnoreCase(chosen)) { matched = j; break; }
            }
            if (matched == null) return "ERR invalid_job";
            stimulusJob = matched;
            lastPolicyChangeAtMs.put(dial, now);
            final String boostJob = matched;
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "jobs boost " + boostJob + " exp 1.1 7d");
            saveState();
            logEvent("policy", actorName, "Jobs Stimulus (+10% XP, 7d) -> " + matched, 0.0);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eactivated &a+10% XP Stimulus &efor &6" + matched + " &7(7 days)!"));
            return "OK stimulus_job=" + matched;
        }
        if (dial.equals("quarry_priority")) {
            String chosen = valRaw.trim().toUpperCase(Locale.ROOT);
            if (chosen.equals("NONE") || chosen.equals("OFF")) {
                quarryPriority = "NONE";
                lastPolicyChangeAtMs.put(dial, now);
                updateExternalConfig("GrandLandQuarry", cfg -> cfg.set("priority-material", "NONE"), "grandlandquarry:quarry reload");
                saveState();
                logEvent("policy", actorName, "Quarry Priority Contract cleared", 0.0);
                Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &ecleared the State Quarry Priority Contract."));
                return "OK quarry_priority=NONE";
            }
            String matched = null;
            for (String m : priorityMaterials) {
                if (m.equalsIgnoreCase(chosen)) { matched = m.toUpperCase(Locale.ROOT); break; }
            }
            if (matched == null) return "ERR invalid_material";
            final String fMat = matched;
            quarryPriority = fMat;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandQuarry", cfg -> cfg.set("priority-material", fMat), "grandlandquarry:quarry reload");
            saveState();
            String pretty = fMat.replace('_', ' ');
            logEvent("policy", actorName, "Quarry Priority Contract (+20% pay) -> " + pretty, 0.0);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eset &6State Quarry Priority Contract &eto &a" + pretty + " &7(+20% bonus pay)!"));
            return "OK quarry_priority=" + fMat;
        }
        if (dial.equals("quarry_site")) {
            String chosen = valRaw.trim().toUpperCase(Locale.ROOT);
            if (!chosen.equals("OVERWORLD") && !chosen.equals("NETHER")) return "ERR invalid_site";
            if (chosen.equals(quarrySite)) return "ERR already_active";
            quarrySite = chosen;
            lastPolicyChangeAtMs.put(dial, now);
            updateExternalConfig("GrandLandQuarry", cfg -> cfg.set("active-site", chosen), "grandlandquarry:quarry reload");
            saveState();
            String label = chosen.equals("NETHER") ? "Nether Expedition" : "Overworld Quarry";
            logEvent("policy", actorName, "Quarry Site -> " + label, 0.0);
            Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &eGovernor &f" + actorName + " &eswitched the &6State Quarry Site &eto &c" + label + " &7(new /quarry entries; current shifts continue)!"));
            return "OK quarry_site=" + chosen;
        }
        return "ERR unknown_dial";
    }

    private interface ConfigMutator {
        void mutate(YamlConfiguration cfg);
    }

    private void updateExternalConfig(String pluginFolder, ConfigMutator mutator, String reloadCmd) {
        try {
            File cfgFile = new File(new File(getDataFolder().getParentFile(), pluginFolder), "config.yml");
            if (!cfgFile.exists()) {
                getLogger().warning("Policy target config missing: " + cfgFile.getPath());
                return;
            }
            YamlConfiguration cfg = YamlConfiguration.loadConfiguration(cfgFile);
            mutator.mutate(cfg);
            cfg.save(cfgFile);
            if (reloadCmd != null && !reloadCmd.isBlank()) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), reloadCmd);
            }
        } catch (Throwable t) {
            getLogger().warning("Failed applying policy to " + pluginFolder + ": " + t.getMessage());
        }
    }

    private String fileCandidacy(UUID uid, String name, String platform) {
        if (!phase.equals("VOTING")) return "ERR not_voting_phase";
        if (governorUuid != null && governorUuid.equals(uid) && consecutiveTerms >= maxConsecutiveTerms) {
            return "ERR term_limited";
        }
        if (candidates.containsKey(uid)) return "ERR already_running";
        String cleanPlat = sanitizeText(platform, 160);
        if (cleanPlat.length() < 4) return "ERR platform_too_short";
        Economy econ = getEconomy();
        if (econ == null) return "ERR no_economy";
        OfflinePlayer off = Bukkit.getOfflinePlayer(uid);
        if (filingFee > 0.0) {
            if (econ.getBalance(off) < filingFee) return "ERR insufficient_funds";
            EconomyResponse wr = econ.withdrawPlayer(off, filingFee);
            if (!wr.transactionSuccess()) return "ERR payment_failed";
            publicWorksFund = round2(publicWorksFund + filingFee);
        }
        candidates.put(uid, new Candidate(uid, name, cleanPlat, System.currentTimeMillis()));
        saveState();
        logEvent("candidacy", name, cleanPlat, filingFee);
        Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &e" + name + " &ais running for Governor! &7\"" + cleanPlat + "\""));
        return "OK filed";
    }

    private String castVote(UUID voterUid, String voterName, String candidateName) {
        if (!phase.equals("VOTING")) return "ERR not_voting_phase";
        Candidate found = null;
        for (Candidate c : candidates.values()) {
            if (c.name.equalsIgnoreCase(candidateName) || c.uuid.toString().equalsIgnoreCase(candidateName)) {
                found = c;
                break;
            }
        }
        if (found == null) return "ERR candidate_not_found";
        votes.put(voterUid, found.uuid);
        saveState();
        logEvent("vote", voterName, "Cast ballot", 0.0);
        return "OK voted_for_" + found.name;
    }

    private String donateToFund(UUID uid, String name, double amt) {
        amt = round2(amt);
        if (!Double.isFinite(amt) || amt <= 0.0) return "ERR bad_amount";
        Economy econ = getEconomy();
        if (econ == null) return "ERR no_economy";
        OfflinePlayer off = Bukkit.getOfflinePlayer(uid);
        if (econ.getBalance(off) < amt) return "ERR insufficient_funds";
        if (!econ.withdrawPlayer(off, amt).transactionSuccess()) return "ERR payment_failed";
        publicWorksFund = round2(publicWorksFund + amt);
        saveState();
        logEvent("donate", name, "Public Works donation", amt);
        Bukkit.broadcastMessage(color("&8[&6GLX Government&8] &e" + name + " &adonated &6" + currency + MONEY_FMT.format(amt) + " &ato the Public Works Fund!"));
        return "OK donated_" + MONEY_FMT.format(amt);
    }

    private String signRecall(UUID uid, String name) {
        if (!phase.equals("GOVERNING")) return "ERR not_governing_phase";
        if (governorUuid == null) return "ERR no_governor";
        if (recallSignatures.contains(uid)) return "ERR already_signed";
        recallSignatures.add(uid);
        int needed = recallThreshold();
        logEvent("recall_sign", name, "Petition " + recallSignatures.size() + "/" + needed, 0.0);
        if (recallSignatures.size() >= needed) {
            Bukkit.broadcastMessage(color("&8[&cGLX Recall&8] &cNo-confidence threshold reached (&e" + recallSignatures.size() + "/" + needed + "&c)! A snap election has been triggered!"));
            startElection("Recall Petition");
            return "OK recall_triggered";
        }
        saveState();
        return "OK signed_" + recallSignatures.size() + "/" + needed;
    }

    private String createBounty(String actorName, double reward, String title, boolean bypassRails) {
        reward = round2(reward);
        if (!Double.isFinite(reward) || reward <= 0.0) return "ERR bad_amount";
        if (!bypassRails) {
            if (maxBountyReward > 0.0 && reward > maxBountyReward) {
                return "ERR max_bounty_" + MONEY_FMT.format(maxBountyReward);
            }
            if (bountyCooldownHours > 0) {
                long remMs = (lastBountyAtMs + bountyCooldownHours * HOUR_MS) - System.currentTimeMillis();
                if (remMs > 0L) {
                    return "ERR bounty_cooldown_" + Math.max(1L, (long) Math.ceil(remMs / (double) HOUR_MS)) + "h";
                }
            }
            if (publicWorksFund - reward < bountyMinReserve) {
                return "ERR min_reserve_" + MONEY_FMT.format(bountyMinReserve);
            }
        }
        if (publicWorksFund < reward) return "ERR insufficient_fund";
        String cleanTitle = sanitizeText(title, 120);
        if (cleanTitle.length() < 3) return "ERR title_too_short";
        int id = nextBountyId++;
        publicWorksFund = round2(publicWorksFund - reward);
        lastBountyAtMs = System.currentTimeMillis();
        bounties.put(id, new Bounty(id, cleanTitle, reward, actorName, lastBountyAtMs, "OPEN", "", 0L));
        saveState();
        logEvent("bounty_create", actorName, "#" + id + " " + cleanTitle, reward);
        Bukkit.broadcastMessage(color("&8[&6GLX Bounty&8] &aNew Public Works Bounty &e#" + id + " &6(" + currency + MONEY_FMT.format(reward) + ")&f: " + cleanTitle));
        return "OK bounty_#" + id;
    }

    private static OfflinePlayer resolveKnownPlayer(String rawName) {
        if (rawName == null || rawName.isBlank()) return null;
        String clean = rawName.trim();
        Player online = Bukkit.getPlayerExact(clean);
        if (online != null) return online;
        if (!clean.startsWith(".")) {
            Player bedrockOnline = Bukkit.getPlayerExact("." + clean);
            if (bedrockOnline != null) return bedrockOnline;
        }
        OfflinePlayer off = Bukkit.getOfflinePlayer(clean);
        if (off.isOnline() || off.hasPlayedBefore()) return off;
        if (!clean.startsWith(".")) {
            OfflinePlayer bedrockOff = Bukkit.getOfflinePlayer("." + clean);
            if (bedrockOff.isOnline() || bedrockOff.hasPlayedBefore()) return bedrockOff;
        }
        return null;
    }

    private boolean hasOfflineOrOnlinePerm(UUID uuid, String permission) {
        Player online = Bukkit.getPlayer(uuid);
        if (online != null && online.isOnline()) {
            return online.hasPermission(permission);
        }
        try {
            Class<?> providerCls = Class.forName("net.luckperms.api.LuckPermsProvider");
            Object lp = providerCls.getMethod("get").invoke(null);
            Object userManager = lp.getClass().getMethod("getUserManager").invoke(lp);
            Object user = userManager.getClass().getMethod("getUser", UUID.class).invoke(userManager, uuid);
            if (user == null) {
                Object future = userManager.getClass().getMethod("loadUser", UUID.class).invoke(userManager, uuid);
                if (future instanceof java.util.concurrent.CompletableFuture<?> cf) {
                    user = cf.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS);
                }
            }
            if (user != null) {
                Object cachedData = user.getClass().getMethod("getCachedData").invoke(user);
                Object permData = cachedData.getClass().getMethod("getPermissionData").invoke(cachedData);
                Object tristate = permData.getClass().getMethod("checkPermission", String.class).invoke(permData, permission);
                Object boolRes = tristate.getClass().getMethod("asBoolean").invoke(tristate);
                return Boolean.TRUE.equals(boolRes);
            }
        } catch (Throwable t) {
            getLogger().warning("LuckPerms offline permission check failed for " + uuid + ": " + t.getMessage());
        }
        return false;
    }

    private String awardBounty(UUID actorUuid, String actorName, int id, String targetName, boolean isAdmin) {
        Bounty b = bounties.get(id);
        if (b == null || !b.status.equals("OPEN")) return "ERR bounty_not_open";
        OfflinePlayer target = resolveKnownPlayer(targetName);
        if (target == null) return "ERR unknown_player";
        if (!isAdmin && target.getUniqueId().equals(actorUuid)) return "ERR cannot_award_self";
        String resolvedTargetName = target.getName() != null ? target.getName() : targetName;
        if (actorName.equalsIgnoreCase(resolvedTargetName) && !isAdmin) return "ERR cannot_award_self";
        Economy econ = getEconomy();
        if (econ == null) return "ERR no_economy";
        econ.depositPlayer(target, b.reward);
        b.status = "AWARDED";
        b.awardedTo = resolvedTargetName;
        b.completedAtMs = System.currentTimeMillis();
        saveState();
        logEvent("bounty_award", actorName, "#" + id + " awarded to " + b.awardedTo, b.reward);
        Bukkit.broadcastMessage(color("&8[&6GLX Bounty&8] &e" + b.awardedTo + " &awon Bounty &e#" + id + " &6(" + currency + MONEY_FMT.format(b.reward) + ")&7: " + b.title));
        return "OK awarded_#" + id;
    }

    private String cancelBounty(String actorName, int id) {
        Bounty b = bounties.get(id);
        if (b == null || !b.status.equals("OPEN")) return "ERR bounty_not_open";
        b.status = "CANCELLED";
        b.completedAtMs = System.currentTimeMillis();
        publicWorksFund = round2(publicWorksFund + b.reward);
        saveState();
        logEvent("bounty_cancel", actorName, "#" + id + " refunded", b.reward);
        return "OK cancelled_#" + id;
    }

    private String issueDecree(String actorName, String text, boolean bypassCooldown) {
        long now = System.currentTimeMillis();
        if (!bypassCooldown && decreeCooldownHours > 0) {
            long remMs = (lastDecreeAtMs + decreeCooldownHours * HOUR_MS) - now;
            if (remMs > 0L) return "ERR cooldown_" + Math.max(1L, remMs / HOUR_MS) + "h";
        }
        String clean = sanitizeText(text, 180);
        if (clean.length() < 4) return "ERR text_too_short";
        int id = nextDecreeId++;
        lastDecreeAtMs = now;
        decrees.add(0, new Decree(id, actorName, clean, now));
        while (decrees.size() > 20) decrees.remove(decrees.size() - 1);
        saveState();
        logEvent("decree", actorName, clean, 0.0);
        Bukkit.broadcastMessage(color("&8[&6State Decree&8] &e" + actorName + "&f: " + clean));
        return "OK decree_#" + id;
    }

    @EventHandler
    public void onPlayerJoin(PlayerJoinEvent event) {
        if (!decreeLoginEnabled || decrees.isEmpty()) return;
        final Player p = event.getPlayer();
        final Decree latest = decrees.get(0);
        if (latest == null || latest.text == null || latest.text.isBlank()) return;
        final String msg = color("&8[&6State Decree&8] &e" + latest.author + "&f: " + latest.text);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) p.sendMessage(msg);
        }, 60L);
    }

    // -------------------- Commands --------------------

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String sub = args.length > 0 ? args[0].toLowerCase(Locale.ROOT) : "info";
        boolean isAdmin = sender instanceof ConsoleCommandSender || sender.hasPermission("grandlandgov.admin");

        if (sub.equals("reload")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            loadSettings();
            loadState();
            sender.sendMessage(color("&aGrandLandGov reloaded (phase=" + phase + ", term=" + termNumber + ")."));
            return true;
        }
        if (sub.equals("webop")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            handleWebOp(sender, args, false);
            return true;
        }
        if (sub.equals("webop_admin")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            handleWebOp(sender, args, true);
            return true;
        }
        if (sub.equals("startelection")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            startElection("Admin Trigger");
            sender.sendMessage(color("&aElection started."));
            return true;
        }
        if (sub.equals("endelection")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            endElection(sender.getName());
            sender.sendMessage(color("&aElection closed & tallied."));
            return true;
        }
        if (sub.equals("fund")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            double amt = args.length > 1 ? parseNum(args[1]) : 0.0;
            if (!Double.isFinite(amt) || amt <= 0.0) { sender.sendMessage(color("&eUsage: /gov fund <amount>")); return true; }
            publicWorksFund = round2(publicWorksFund + amt);
            saveState();
            logEvent("fund", sender.getName(), "State funding deposit", amt);
            sender.sendMessage(color("&aAdded " + currency + MONEY_FMT.format(amt) + " to Public Works Fund (now " + currency + MONEY_FMT.format(publicWorksFund) + ")."));
            return true;
        }
        if (sub.equals("deduct")) {
            if (!isAdmin) { sender.sendMessage(color("&cNo permission.")); return true; }
            double amt = args.length > 1 ? parseNum(args[1]) : 0.0;
            if (!Double.isFinite(amt) || amt <= 0.0) { sender.sendMessage(color("&eUsage: /gov deduct <amount>")); return true; }
            double actual = round2(Math.min(publicWorksFund, amt));
            publicWorksFund = round2(Math.max(0.0, publicWorksFund - actual));
            saveState();
            logEvent("deduct", sender.getName(), "Admin adjustment", actual);
            sender.sendMessage(color("&eDeducted " + currency + MONEY_FMT.format(actual) + " from Public Works Fund (now " + currency + MONEY_FMT.format(publicWorksFund) + ")."));
            return true;
        }
        if (sub.equals("info")) {
            sendInfo(sender);
            return true;
        }
        if (sub.equals("candidates")) {
            if (candidates.isEmpty()) { sender.sendMessage(color("&7No active candidates. Phase: &e" + phase)); return true; }
            sender.sendMessage(color("&6&lElection Candidates &8(" + candidates.size() + ")"));
            for (Candidate c : candidates.values()) {
                sender.sendMessage(color("  &e" + c.name + " &8— &f\"" + c.platform + "\""));
            }
            return true;
        }
        if (sub.equals("bounties")) {
            int count = 0;
            sender.sendMessage(color("&6&lOpen Public Works Bounties"));
            for (Bounty b : bounties.values()) {
                if (!b.status.equals("OPEN")) continue;
                count++;
                sender.sendMessage(color("  &e#" + b.id + " &6(" + currency + MONEY_FMT.format(b.reward) + ") &f" + b.title));
            }
            if (count == 0) sender.sendMessage(color("  &7No open bounties."));
            return true;
        }

        if (!(sender instanceof Player p)) {
            sender.sendMessage("This subcommand is for in-game players.");
            return true;
        }
        boolean isGov = governorUuid != null && governorUuid.equals(p.getUniqueId());

        if (sub.equals("run")) {
            if (!p.hasPermission("grandlandgov.run")) { p.sendMessage(color("&cMerchant+ rank required to run for Governor.")); return true; }
            if (args.length < 2) { p.sendMessage(color("&eUsage: /gov run <short platform> &7(" + currency + MONEY_FMT.format(filingFee) + " filing fee)")); return true; }
            String plat = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            String res = fileCandidacy(p.getUniqueId(), p.getName(), plat);
            p.sendMessage(color(res.startsWith("OK") ? "&aYou are now on the ballot!" : "&cFailed: " + res));
            return true;
        }
        if (sub.equals("withdraw")) {
            if (candidates.remove(p.getUniqueId()) == null) { p.sendMessage(color("&cYou are not on the ballot.")); return true; }
            votes.values().removeIf(v -> v.equals(p.getUniqueId()));
            saveState();
            logEvent("withdraw", p.getName(), "Withdrew candidacy", 0.0);
            p.sendMessage(color("&eCandidacy withdrawn (filing fee is non-refundable)."));
            return true;
        }
        if (sub.equals("vote")) {
            if (!p.hasPermission("grandlandgov.vote")) { p.sendMessage(color("&cCitizen+ rank required to vote.")); return true; }
            if (args.length < 2) { p.sendMessage(color("&eUsage: /gov vote <candidate>")); return true; }
            String res = castVote(p.getUniqueId(), p.getName(), args[1]);
            p.sendMessage(color(res.startsWith("OK") ? "&aBallot cast for &e" + args[1] + "&a!" : "&cFailed: " + res));
            return true;
        }
        if (sub.equals("donate")) {
            double amt = args.length > 1 ? parseNum(args[1]) : 0.0;
            String res = donateToFund(p.getUniqueId(), p.getName(), amt);
            p.sendMessage(color(res.startsWith("OK") ? "&aThank you for donating to the Public Works Fund!" : "&cFailed: " + res));
            return true;
        }
        if (sub.equals("recall")) {
            if (!p.hasPermission("grandlandgov.vote")) { p.sendMessage(color("&cCitizen+ rank required.")); return true; }
            String res = signRecall(p.getUniqueId(), p.getName());
            p.sendMessage(color(res.startsWith("OK") ? "&e" + res : "&cFailed: " + res));
            return true;
        }
        if (sub.equals("policy")) {
            if (!isGov && !isAdmin) { p.sendMessage(color("&cOnly the sitting Governor can adjust policies.")); return true; }
            if (args.length < 3) { p.sendMessage(color("&eUsage: /gov policy <flea_fee|company_upkeep|quarry_ratio|quarry_priority|quarry_site|savings_interest|vault_fee|vault_threshold|checking_mult|stimulus_job> <value>")); return true; }
            String res = applyPolicy(args[1], args[2], p.getName(), isAdmin);
            p.sendMessage(color(res.startsWith("OK") ? "&aPolicy applied: &f" + res : "&cFailed: " + res));
            return true;
        }
        if (sub.equals("bounty")) {
            if (!isGov && !isAdmin) { p.sendMessage(color("&cOnly the sitting Governor can manage bounties.")); return true; }
            if (args.length < 2) { p.sendMessage(color("&eUsage: /gov bounty <create <reward> <title>|award <id> <player>|cancel <id>>")); return true; }
            String act = args[1].toLowerCase(Locale.ROOT);
            if (act.equals("create") && args.length >= 4) {
                double rw = parseNum(args[2]);
                String title = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                String res = createBounty(p.getName(), rw, title, isAdmin);
                p.sendMessage(color(res.startsWith("OK") ? "&aCreated " + res : "&cFailed: " + res));
                return true;
            }
            if (act.equals("award") && args.length >= 4) {
                int id = (int) parseNum(args[2]);
                String res = awardBounty(p.getUniqueId(), p.getName(), id, args[3], isAdmin);
                p.sendMessage(color(res.startsWith("OK") ? "&aAwarded " + res : "&cFailed: " + res));
                return true;
            }
            if (act.equals("cancel") && args.length >= 3) {
                int id = (int) parseNum(args[2]);
                String res = cancelBounty(p.getName(), id);
                p.sendMessage(color(res.startsWith("OK") ? "&eCancelled " + res : "&cFailed: " + res));
                return true;
            }
            p.sendMessage(color("&eUsage: /gov bounty <create <reward> <title>|award <id> <player>|cancel <id>>"));
            return true;
        }
        if (sub.equals("decree")) {
            if (!isGov && !isAdmin) { p.sendMessage(color("&cOnly the sitting Governor can issue decrees.")); return true; }
            if (args.length < 2) { p.sendMessage(color("&eUsage: /gov decree <message>")); return true; }
            String txt = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
            String res = issueDecree(p.getName(), txt, isAdmin);
            p.sendMessage(color(res.startsWith("OK") ? "&aDecree issued!" : "&cFailed: " + res));
            return true;
        }

        sendInfo(p);
        return true;
    }

    private void handleWebOp(CommandSender sender, String[] args, boolean adminBypass) {
        // /gov webop|webop_admin <actorUuid> <op> [args...]
        if (args.length < 3) { sender.sendMessage("ERR bad_args"); return; }
        UUID actorUuid;
        try { actorUuid = UUID.fromString(args[1]); } catch (Throwable t) { sender.sendMessage("ERR bad_uuid"); return; }
        String op = args[2].toLowerCase(Locale.ROOT);
        OfflinePlayer off = Bukkit.getOfflinePlayer(actorUuid);
        String actorName = off.getName() != null ? off.getName() : "Citizen";
        boolean isGov = adminBypass || (governorUuid != null && governorUuid.equals(actorUuid));

        if (op.equals("vote") && args.length >= 4) {
            if (!adminBypass && !hasOfflineOrOnlinePerm(actorUuid, "grandlandgov.vote")) {
                sender.sendMessage("ERR citizen_rank_required");
                return;
            }
            sender.sendMessage(castVote(actorUuid, actorName, args[3]));
            return;
        }
        if (op.equals("run") && args.length >= 4) {
            if (!adminBypass && !hasOfflineOrOnlinePerm(actorUuid, "grandlandgov.run")) {
                sender.sendMessage("ERR merchant_rank_required");
                return;
            }
            sender.sendMessage(fileCandidacy(actorUuid, actorName, decodeArg(args[3])));
            return;
        }
        if (op.equals("withdraw_run")) {
            if (candidates.remove(actorUuid) == null) { sender.sendMessage("ERR not_candidate"); return; }
            votes.values().removeIf(v -> v.equals(actorUuid));
            saveState();
            logEvent("withdraw", actorName, "Withdrew candidacy", 0.0);
            sender.sendMessage("OK withdrawn");
            return;
        }
        if (op.equals("donate") && args.length >= 4) {
            sender.sendMessage(donateToFund(actorUuid, actorName, parseNum(args[3])));
            return;
        }
        if (op.equals("recall")) {
            if (!adminBypass && !hasOfflineOrOnlinePerm(actorUuid, "grandlandgov.vote")) {
                sender.sendMessage("ERR citizen_rank_required");
                return;
            }
            sender.sendMessage(signRecall(actorUuid, actorName));
            return;
        }
        if (op.equals("policy") && args.length >= 5) {
            if (!isGov) { sender.sendMessage("ERR governor_only"); return; }
            sender.sendMessage(applyPolicy(args[3], args[4], actorName, adminBypass));
            return;
        }
        if (op.equals("bounty_create") && args.length >= 5) {
            if (!isGov) { sender.sendMessage("ERR governor_only"); return; }
            sender.sendMessage(createBounty(actorName, parseNum(args[3]), decodeArg(args[4]), adminBypass));
            return;
        }
        if (op.equals("bounty_award") && args.length >= 5) {
            if (!isGov) { sender.sendMessage("ERR governor_only"); return; }
            sender.sendMessage(awardBounty(actorUuid, actorName, (int) parseNum(args[3]), args[4], adminBypass));
            return;
        }
        if (op.equals("bounty_cancel") && args.length >= 4) {
            if (!isGov) { sender.sendMessage("ERR governor_only"); return; }
            sender.sendMessage(cancelBounty(actorName, (int) parseNum(args[3])));
            return;
        }
        if (op.equals("decree") && args.length >= 4) {
            if (!isGov) { sender.sendMessage("ERR governor_only"); return; }
            sender.sendMessage(issueDecree(actorName, decodeArg(args[3]), adminBypass));
            return;
        }
        if (op.equals("admin_start_election")) {
            if (!adminBypass) { sender.sendMessage("ERR admin_only"); return; }
            startElection("Admin Trigger (Web)");
            sender.sendMessage("OK election_started");
            return;
        }
        if (op.equals("admin_end_election")) {
            if (!adminBypass) { sender.sendMessage("ERR admin_only"); return; }
            endElection(actorName);
            sender.sendMessage("OK election_ended");
            return;
        }
        if (op.equals("admin_fund") && args.length >= 4) {
            if (!adminBypass) { sender.sendMessage("ERR admin_only"); return; }
            double amt = parseNum(args[3]);
            if (!Double.isFinite(amt) || amt <= 0.0) { sender.sendMessage("ERR bad_amount"); return; }
            publicWorksFund = round2(publicWorksFund + amt);
            saveState();
            logEvent("fund", actorName, "State funding deposit (Web)", amt);
            sender.sendMessage("OK funded_" + MONEY_FMT.format(amt));
            return;
        }
        sender.sendMessage("ERR unknown_op");
    }

    private void sendInfo(CommandSender s) {
        s.sendMessage(color("&6&lGrand Land Government &8— Term #" + termNumber + " &7(" + phase + ")"));
        s.sendMessage(color("  &7Governor: &6" + (governorName.isBlank() ? "Caretaker (The State)" : governorName)
            + " &8| &7Public Works Fund: &a" + currency + MONEY_FMT.format(publicWorksFund)));
        if (!council.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (CouncilSeat cs : council) names.add(cs.name);
            s.sendMessage(color("  &7Council: &f" + String.join(", ", names)));
        }
        s.sendMessage(color("  &7Policies: &f/flea &e" + fleaListingFeePct + "% &8| &fUpkeep &e" + currency + MONEY_FMT.format(companyDailyUpkeep) + "/d &8| &fQuarry &e" + Math.round(quarryFleaRatio * 100) + "% &8| &fSite &c" + quarrySite + " &8| &fPriority &6" + quarryPriority + " &8| &fStimulus &a" + stimulusJob));
        s.sendMessage(color("  &7Bank: &fInt &a" + savingsInterestPct + "%/d &8| &fVault &c" + vaultFeePct + "%/d &7>" + currency + Math.round(vaultThreshold / 1000.0) + "k &8| &fChk &e" + checkingCapMult + "×"));
        s.sendMessage(color("  &7Manage & vote at &bgrandland.net &7→ &6Government &8| &e/gov candidates &8| &e/gov bounties"));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (args.length == 1) {
            List<String> list = new ArrayList<>(Arrays.asList("info", "candidates", "run", "withdraw", "vote", "donate", "recall", "bounties", "bounty", "policy", "decree"));
            if (sender.hasPermission("grandlandgov.admin")) {
                list.addAll(Arrays.asList("startelection", "endelection", "fund", "reload"));
            }
            String pre = args[0].toLowerCase(Locale.ROOT);
            list.removeIf(s -> !s.startsWith(pre));
            return list;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("policy")) {
            return Arrays.asList("flea_fee", "company_upkeep", "quarry_ratio", "quarry_priority", "quarry_site", "savings_interest", "vault_fee", "vault_threshold", "checking_mult", "stimulus_job");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("bounty")) {
            return Arrays.asList("create", "award", "cancel");
        }
        return Collections.emptyList();
    }

    private static String decodeArg(String raw) {
        if (raw == null) return "";
        if (raw.startsWith("b64:")) {
            try {
                byte[] bytes = Base64.getUrlDecoder().decode(raw.substring(4));
                return new String(bytes, StandardCharsets.UTF_8);
            } catch (Throwable ignored) {
                return "";
            }
        }
        return raw.replace('_', ' ');
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) return "";
        String clean = raw.replaceAll("[\\r\\n\\t§&]+", " ").replaceAll("\\s{2,}", " ").trim();
        return clean.length() > maxLen ? clean.substring(0, maxLen) : clean;
    }

    private static double parseNum(String s) {
        try {
            String t = s.toLowerCase(Locale.ROOT).trim();
            double mult = 1.0;
            if (t.endsWith("k")) { mult = 1_000.0; t = t.substring(0, t.length() - 1); }
            else if (t.endsWith("m")) { mult = 1_000_000.0; t = t.substring(0, t.length() - 1); }
            double v = Double.parseDouble(t) * mult;
            if (!Double.isFinite(v) || Math.abs(v) > 1_000_000_000.0) return Double.NaN;
            return v;
        } catch (Throwable ignored) { return Double.NaN; }
    }

    private static double round2(double v) { return Math.round(v * 100.0) / 100.0; }
    private static double round3(double v) { return Math.round(v * 1000.0) / 1000.0; }
    private static String color(String s) { return ChatColor.translateAlternateColorCodes('&', s); }
}
