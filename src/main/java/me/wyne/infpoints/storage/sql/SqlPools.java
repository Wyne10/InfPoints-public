package me.wyne.infpoints.storage.sql;

import com.j256.ormlite.support.ConnectionSource;
import me.wyne.infpoints.storage.SqlConnectionConfig;
import me.wyne.infpoints.storage.StorageException;
import me.wyne.infpoints.storage.StorageUnavailableException;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class SqlPools implements AutoCloseable {

    @FunctionalInterface
    interface Opener {
        @NotNull ManagedPool open(@NotNull SqlConnectionConfig config, int maxPoolSize) throws SQLException;
    }

    interface ManagedPool extends AutoCloseable {
        @NotNull ConnectionSource source();
    }

    private final Opener opener;
    private final Supplier<Logger> logger;
    private final Consumer<ConnectionSource> onEvict;
    private final Map<SqlConnectionConfig, ManagedPool> pools = new ConcurrentHashMap<>();
    private final Object lock = new Object();
    private volatile boolean closed;

    SqlPools(@NotNull Opener opener, @NotNull Supplier<Logger> logger, @NotNull Consumer<ConnectionSource> onEvict) {
        this.opener = opener;
        this.logger = logger;
        this.onEvict = onEvict;
    }

    @NotNull ConnectionSource acquire(@NotNull SqlConnectionConfig config, int maxPoolSize) throws StorageException {
        if (closed)
            throw new StorageUnavailableException("InfPoints is shutting down");
        ManagedPool existing = pools.get(config);
        if (existing != null)
            return existing.source();
        synchronized (lock) {
            if (closed)
                throw new StorageUnavailableException("InfPoints is shutting down");
            existing = pools.get(config);
            if (existing != null)
                return existing.source();
            ManagedPool opened;
            try {
                opened = opener.open(config, maxPoolSize);
            } catch (NoSuchMethodError e) {
                throw new StorageException("ConnectionSource 2.2.0 or newer is required for custom SQL connections");
            } catch (SQLException | RuntimeException e) {
                throw new StorageException("Couldn't open SQL connection pool for '" + config.jdbcUrl() + "'", e);
            }
            pools.put(config, opened);
            return opened.source();
        }
    }

    void retain(@NotNull Set<SqlConnectionConfig> active) {
        List<Map.Entry<SqlConnectionConfig, ManagedPool>> removed = new ArrayList<>();
        synchronized (lock) {
            Iterator<Map.Entry<SqlConnectionConfig, ManagedPool>> iterator = pools.entrySet().iterator();
            while (iterator.hasNext()) {
                Map.Entry<SqlConnectionConfig, ManagedPool> entry = iterator.next();
                if (!active.contains(entry.getKey())) {
                    removed.add(entry);
                    iterator.remove();
                }
            }
        }
        for (Map.Entry<SqlConnectionConfig, ManagedPool> entry : removed)
            closePool(entry.getKey(), entry.getValue());
    }

    @Override
    public void close() {
        List<Map.Entry<SqlConnectionConfig, ManagedPool>> all;
        synchronized (lock) {
            if (closed)
                return;
            closed = true;
            all = new ArrayList<>(pools.entrySet());
            pools.clear();
        }
        for (Map.Entry<SqlConnectionConfig, ManagedPool> entry : all)
            closePool(entry.getKey(), entry.getValue());
    }

    private void closePool(SqlConnectionConfig config, ManagedPool pool) {
        onEvict.accept(pool.source());
        try {
            pool.close();
        } catch (Exception e) {
            logger.get().error("Couldn't close SQL connection pool for '{}'", config.jdbcUrl(), e);
        }
    }

}
