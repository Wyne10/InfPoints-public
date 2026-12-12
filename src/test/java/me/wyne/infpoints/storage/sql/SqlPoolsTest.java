package me.wyne.infpoints.storage.sql;

import com.j256.ormlite.jdbc.DataSourceConnectionSource;
import com.j256.ormlite.support.ConnectionSource;
import me.wyne.infpoints.point.PointDefinition;
import me.wyne.infpoints.storage.SqlConnectionConfig;
import me.wyne.infpoints.storage.StorageException;
import me.wyne.infpoints.storage.StorageUnavailableException;
import org.bukkit.configuration.MemoryConfiguration;
import org.h2.jdbcx.JdbcConnectionPool;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SqlPoolsTest {

    private static final Logger LOGGER = LoggerFactory.getLogger(SqlPoolsTest.class);
    private static final AtomicInteger DATABASES = new AtomicInteger();

    private final List<AutoCloseable> resources = new ArrayList<>();

    @AfterEach
    void closeResources() throws Exception {
        for (int i = resources.size() - 1; i >= 0; i--)
            resources.get(i).close();
    }

    @Test
    void deduplicatesIdenticalConfigsAndClosesUnusedOnRetain() throws Exception {
        AtomicInteger opened = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        List<Integer> sizes = new ArrayList<>();
        List<ConnectionSource> evicted = new ArrayList<>();
        SqlPools pools = new SqlPools((config, maxPoolSize) -> {
            opened.incrementAndGet();
            sizes.add(maxPoolSize);
            return fakePool(closed);
        }, () -> LOGGER, evicted::add);
        resources.add(pools);

        SqlConnectionConfig first = new SqlConnectionConfig("jdbc:h2:mem:first", "user", "pass");
        SqlConnectionConfig sameAsFirst = new SqlConnectionConfig("  jdbc:h2:mem:first  ", "user", "pass");
        SqlConnectionConfig differentPass = new SqlConnectionConfig("jdbc:h2:mem:first", "user", "other");
        SqlConnectionConfig second = new SqlConnectionConfig("jdbc:h2:mem:second", "user", "pass");

        ConnectionSource s1 = pools.acquire(first, 5);
        assertSame(s1, pools.acquire(sameAsFirst, 4));
        ConnectionSource s2 = pools.acquire(differentPass, 4);
        ConnectionSource s3 = pools.acquire(second, 4);
        assertNotSame(s1, s2);
        assertNotSame(s1, s3);
        assertEquals(3, opened.get());
        assertEquals(List.of(5, 4, 4), sizes);

        pools.retain(Set.of(first));
        assertEquals(2, closed.get());
        assertEquals(2, evicted.size());
        assertTrue(evicted.contains(s2));
        assertTrue(evicted.contains(s3));
        assertSame(s1, pools.acquire(first, 5));

        pools.close();
        assertEquals(3, closed.get());
        assertTrue(evicted.contains(s1));
        assertThrows(StorageUnavailableException.class, () -> pools.acquire(first, 5));
    }

    @Test
    void translatesOpenerFailures() {
        SqlConnectionConfig config = new SqlConnectionConfig("jdbc:h2:mem:broken", "sa", "secret");

        SqlPools oldConnectionSource = new SqlPools((c, maxPoolSize) -> {
            throw new NoSuchMethodError("openHikariOrmLitePool");
        }, () -> LOGGER, source -> {});
        resources.add(oldConnectionSource);
        StorageException unsupported = assertThrows(StorageException.class, () -> oldConnectionSource.acquire(config, 4));
        assertTrue(unsupported.getMessage().contains("2.2.0"));

        AtomicInteger attempts = new AtomicInteger();
        SqlPools failing = new SqlPools((c, maxPoolSize) -> {
            attempts.incrementAndGet();
            throw new SQLException("bad url");
        }, () -> LOGGER, source -> {});
        resources.add(failing);
        assertThrows(StorageException.class, () -> failing.acquire(config, 4));
        assertThrows(StorageException.class, () -> failing.acquire(config, 4));
        assertEquals(2, attempts.get());
    }

    @Test
    void parsesSqlConnectionConfigFromSectionsAndPointDefinitions() {
        assertNull(SqlConnectionConfig.fromSection(null));

        MemoryConfiguration empty = new MemoryConfiguration();
        assertNull(SqlConnectionConfig.fromSection(empty));

        MemoryConfiguration blank = new MemoryConfiguration();
        blank.set("jdbcUrl", "   ");
        blank.set("username", "");
        blank.set("password", "");
        assertNull(SqlConnectionConfig.fromSection(blank));

        MemoryConfiguration missingUrl = new MemoryConfiguration();
        missingUrl.set("username", "root");
        assertThrows(IllegalArgumentException.class, () -> SqlConnectionConfig.fromSection(missingUrl));

        MemoryConfiguration sqlite = new MemoryConfiguration();
        sqlite.set("jdbcUrl", " jdbc:sqlite:./points.db ");
        SqlConnectionConfig sqliteConfig = SqlConnectionConfig.fromSection(sqlite);
        assertEquals(new SqlConnectionConfig("jdbc:sqlite:./points.db", "", ""), sqliteConfig);

        SqlConnectionConfig withPassword = new SqlConnectionConfig("jdbc:mysql://localhost/db", "admin", "top-secret");
        assertFalse(withPassword.toString().contains("top-secret"));

        PointDefinition.Factory factory = new PointDefinition.Factory();

        MemoryConfiguration defaultSqlPoint = new MemoryConfiguration();
        defaultSqlPoint.set("type", "SQL");
        assertNull(factory.create("coins", defaultSqlPoint).sqlConfig());

        MemoryConfiguration customSqlPoint = new MemoryConfiguration();
        customSqlPoint.set("type", "SQL");
        customSqlPoint.set("sql.jdbcUrl", "jdbc:mysql://localhost:3306/coins");
        customSqlPoint.set("sql.username", "coins");
        customSqlPoint.set("sql.password", "pass");
        assertEquals(
                new SqlConnectionConfig("jdbc:mysql://localhost:3306/coins", "coins", "pass"),
                factory.create("coins", customSqlPoint).sqlConfig()
        );

        MemoryConfiguration invalidSqlPoint = new MemoryConfiguration();
        invalidSqlPoint.set("type", "SQL");
        invalidSqlPoint.set("sql.username", "coins");
        assertThrows(IllegalArgumentException.class, () -> factory.create("coins", invalidSqlPoint));

        MemoryConfiguration nonSectionSql = new MemoryConfiguration();
        nonSectionSql.set("type", "SQL");
        nonSectionSql.set("sql", "jdbc:mysql://localhost/db");
        assertThrows(IllegalArgumentException.class, () -> factory.create("coins", nonSectionSql));
    }

    private SqlPools.ManagedPool fakePool(AtomicInteger closed) throws SQLException {
        String url = "jdbc:h2:mem:pool" + DATABASES.incrementAndGet() + ";DB_CLOSE_DELAY=-1";
        JdbcConnectionPool pool = JdbcConnectionPool.create(url, "sa", "");
        DataSourceConnectionSource source = new DataSourceConnectionSource(pool, url);
        resources.add(pool::dispose);
        return new SqlPools.ManagedPool() {
            @Override
            public @NotNull ConnectionSource source() {
                return source;
            }

            @Override
            public void close() throws Exception {
                closed.incrementAndGet();
                source.close();
                pool.dispose();
            }
        };
    }

}
