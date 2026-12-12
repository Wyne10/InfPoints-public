package me.wyne.infpoints.storage;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record SqlConnectionConfig(@NotNull String jdbcUrl, @NotNull String username, @NotNull String password) {

    public SqlConnectionConfig {
        jdbcUrl = jdbcUrl.trim();
    }

    public static @Nullable SqlConnectionConfig fromSection(@Nullable ConfigurationSection section) {
        if (section == null)
            return null;
        String jdbcUrl = section.getString("jdbcUrl", "").trim();
        String username = section.getString("username", "");
        String password = section.getString("password", "");
        if (jdbcUrl.isEmpty() && username.isEmpty() && password.isEmpty())
            return null;
        if (jdbcUrl.isEmpty())
            throw new IllegalArgumentException("Missing 'sql.jdbcUrl'");
        return new SqlConnectionConfig(jdbcUrl, username, password);
    }

    public static boolean isBlank(@NotNull ConfigurationSection section) {
        return section.getString("jdbcUrl", "").isBlank()
                && section.getString("username", "").isEmpty()
                && section.getString("password", "").isEmpty();
    }

    @Override
    public @NotNull String toString() {
        return "SqlConnectionConfig[jdbcUrl=" + jdbcUrl + ", username=" + username + "]";
    }

}
