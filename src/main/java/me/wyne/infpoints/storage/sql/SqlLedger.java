package me.wyne.infpoints.storage.sql;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.inject.Inject;
import com.google.inject.Singleton;
import com.j256.ormlite.support.ConnectionSource;
import me.wyne.wutils.common.loadable.Loadable;
import me.wyne.wutils.common.loadable.LoadableMeta;
import me.wyne.wutils.common.loadable.Loader;
import me.wyne.wutils.common.terminable.Terminable;
import me.wyne.wutils.config.Config;
import me.wyne.wutils.config.ConfigEntry;
import me.wyne.connection.api.ConnectionPool;
import me.wyne.connection.api.ConnectionProvider;
import me.wyne.infpoints.InfPoints;
import me.wyne.infpoints.api.PointStorageType;
import me.wyne.infpoints.point.PointDefinition;
import me.wyne.infpoints.point.TransactionExecutor;
import me.wyne.infpoints.storage.AuditReport;
import me.wyne.infpoints.storage.LedgerEntry;
import me.wyne.infpoints.storage.Mutation;
import me.wyne.infpoints.storage.SqlConnectionConfig;
import me.wyne.infpoints.storage.SqlStorage;
import me.wyne.infpoints.storage.StorageException;
import me.wyne.infpoints.storage.StorageResult;
import me.wyne.infpoints.storage.StorageUnavailableException;
import me.wyne.infpoints.storage.ThreadPolicy;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

@SuppressWarnings({"FieldMayBeFinal", "unused"})
@Singleton
@LoadableMeta(priority = -1)
public final class SqlLedger implements SqlStorage, Loadable, Terminable {

    private static final int POINT_POOL_SIZE = 2;

    @ConfigEntry(section = "Storage", comment = "Prefix of the tables InfPoints creates in SQL databases")
    private String tablePrefix = "infpoints_";

    @ConfigEntry(section = "Storage", comment = "Name of this server, stored with every transaction")
    private String serverName = "server";

    @ConfigEntry(section = "Storage", comment = "Seconds a database statement may run before it is cancelled and its transaction rolled back")
    private int queryTimeoutSeconds = 5;

    @ConfigEntry(section = "Storage", comment = "Milliseconds the main thread waits for a free database connection before an operation fails")
    private int syncWaitMillis = 1000;

    @ConfigEntry(section = "SQL", comment = "JDBC URL for SQL points instead of the primary ConnectionSource pool, leave empty to use the primary pool", load = false)
    private String jdbcUrl = "";

    @ConfigEntry(section = "SQL", comment = "Database username for the custom SQL connection", load = false)
    private String username = "";

    @ConfigEntry(section = "SQL", comment = "Database password for the custom SQL connection", load = false)
    private String password = "";

    private final InfPoints plugin;
    private final ConnectionProvider provider;
    private final TransactionExecutor executor;
    private final LedgerDatabase database;
    private final SqlPools pools;
    private final AtomicReference<@Nullable ConnectionSource> lastPrimarySource = new AtomicReference<>();
    private volatile @Nullable SqlConnectionConfig pluginSqlConfig;

    @Inject
    public SqlLedger(InfPoints plugin, ConnectionProvider provider, TransactionExecutor executor) {
        this.plugin = plugin;
        this.provider = provider;
        this.executor = executor;
        this.database = new LedgerDatabase(this::source, this::settings, Bukkit::isPrimaryThread, InfPoints::logger, new JsonFiles());
        this.pools = new SqlPools(this::openSecondaryPool, InfPoints::logger, database::evict);
        Config.global.registerConfigObject(this);
        Loader.global.registerLoadable(this);
        plugin.bind(this);
    }

    @Override
    public void load(@NotNull ConfigurationSection config) {
        ConfigurationSection section = config.getConfigurationSection("sql");
        if (section == null) {
            pluginSqlConfig = null;
            return;
        }
        try {
            pluginSqlConfig = SqlConnectionConfig.fromSection(section);
        } catch (IllegalArgumentException e) {
            InfPoints.logger().warn("Ignoring 'sql' section in config.yml: {}; SQL points will use the primary ConnectionSource pool", e.getMessage());
            pluginSqlConfig = null;
        }
    }

    @Override
    public @NotNull ThreadPolicy threadPolicy() {
        return ThreadPolicy.ANY;
    }

    @Override
    public boolean supportsHistory() {
        return true;
    }

    @Override
    public boolean supportsOfflinePlayers() {
        return true;
    }

    @Override
    public boolean isRemote() {
        return true;
    }

    @Override
    public @Nullable String prepare(@NotNull PointDefinition definition) {
        try {
            database.prepare(definition);
            return null;
        } catch (StorageUnavailableException e) {
            InfPoints.logger().warn("Database is unavailable, point '{}' will be prepared once it can be reached: {}", definition.key(), e.getMessage());
            return null;
        } catch (StorageException e) {
            if (e.getCause() != null)
                InfPoints.logger().error("Couldn't prepare point '{}'", definition.key(), e);
            return e.getMessage();
        }
    }

    @Override
    public long balance(@NotNull PointDefinition definition, @NotNull UUID player) throws StorageException {
        return database.balance(definition, player);
    }

    @Override
    public @NotNull StorageResult apply(@NotNull PointDefinition definition, @NotNull Mutation mutation) throws StorageException {
        return database.apply(definition, mutation);
    }

    @Override
    public @NotNull Map<UUID, Long> balances(@NotNull PointDefinition definition, int offset, int limit) throws StorageException {
        return database.balances(definition, offset, limit);
    }

    @Override
    public @NotNull List<LedgerEntry> history(@NotNull PointDefinition definition, @NotNull UUID player, int offset, int limit) throws StorageException {
        return database.history(definition, player, offset, limit);
    }

    @Override
    public @NotNull Optional<LedgerEntry> transaction(@NotNull PointDefinition definition, long id) throws StorageException {
        return database.transaction(definition, id);
    }

    @Override
    public @NotNull AuditReport audit(@NotNull PointDefinition definition, @Nullable UUID player) throws StorageException {
        return database.audit(definition, player);
    }

    @Override
    public @Nullable SqlConnectionConfig connectionConfig(@NotNull PointDefinition definition) {
        return definition.sqlConfig() != null ? definition.sqlConfig() : pluginSqlConfig;
    }

    @Override
    public void retain(@NotNull Collection<PointDefinition> definitions) {
        Set<SqlConnectionConfig> active = new HashSet<>();
        for (PointDefinition definition : definitions) {
            if (definition.type() != PointStorageType.SQL)
                continue;
            SqlConnectionConfig config = connectionConfig(definition);
            if (config != null)
                active.add(config);
        }
        pools.retain(active);
    }

    @Override
    public void close() {
        database.close();
        pools.close();
    }

    private @Nullable ConnectionSource source(PointDefinition definition) throws StorageException {
        SqlConnectionConfig config = connectionConfig(definition);
        if (config != null) {
            int maxPoolSize = config.equals(pluginSqlConfig) ? executor.threadCount() + 1 : POINT_POOL_SIZE;
            return pools.acquire(config, maxPoolSize);
        }
        return primarySource();
    }

    // Looked up on every use, because reloading ConnectionSource replaces its pool
    private @Nullable ConnectionSource primarySource() {
        ConnectionSource current = null;
        if (provider.isActive()) {
            ConnectionPool<ConnectionSource> pool = provider.getConnectionPool();
            if (pool != null)
                current = pool.getSource();
        }
        ConnectionSource previous = lastPrimarySource.getAndSet(current);
        if (previous != null && previous != current)
            database.evict(previous);
        return current;
    }

    private SqlPools.ManagedPool openSecondaryPool(SqlConnectionConfig config, int maxPoolSize) throws SQLException {
        ConnectionPool<ConnectionSource> pool = provider.openHikariOrmLitePool(
                config.jdbcUrl(),
                config.username(),
                config.password(),
                dataSource -> dataSource.setMaximumPoolSize(maxPoolSize)
        );
        return new SqlPools.ManagedPool() {
            @Override
            public @NotNull ConnectionSource source() {
                return pool.getSource();
            }

            @Override
            public void close() throws Exception {
                pool.close();
            }
        };
    }

    private LedgerSettings settings() {
        return new LedgerSettings(tablePrefix, serverName, queryTimeoutSeconds, syncWaitMillis);
    }

    private final class JsonFiles implements LegacyImports {

        @Override
        public @Nullable Map<String, Double> jsonBalances(@NotNull String point) throws IOException {
            File file = file(point);
            if (!file.isFile())
                return null;
            try (Reader reader = Files.newBufferedReader(file.toPath(), StandardCharsets.UTF_8)) {
                JsonElement root = new JsonParser().parse(reader);
                Map<String, Double> balances = new LinkedHashMap<>();
                if (root.isJsonObject()) {
                    for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet())
                        balances.put(entry.getKey(), entry.getValue().isJsonPrimitive() ? entry.getValue().getAsDouble() : Double.NaN);
                }
                return balances;
            } catch (JsonParseException | IllegalStateException | NumberFormatException e) {
                throw new IOException("Invalid JSON in " + file.getPath(), e);
            }
        }

        @Override
        public void jsonImported(@NotNull String point) {
            File file = file(point);
            if (!file.isFile())
                return;
            try {
                Files.move(file.toPath(), file.toPath().resolveSibling(file.getName() + ".migrated"), StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                InfPoints.logger().error("Imported '{}' but couldn't rename it, rename or remove it manually", file.getPath(), e);
            }
        }

        private File file(String point) {
            return new File(plugin.getDataFolder(), "data/" + point + ".json");
        }

    }

}
