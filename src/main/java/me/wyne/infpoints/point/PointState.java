package me.wyne.infpoints.point;

import me.wyne.infpoints.storage.PointStorage;
import me.wyne.infpoints.storage.SqlConnectionConfig;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public record PointState(@NotNull PointDefinition definition, @NotNull PointStorage storage, @Nullable String unavailableReason,
                         @Nullable SqlConnectionConfig sqlConfig) {

    public boolean available() {
        return unavailableReason == null;
    }

    public @NotNull PointState retire(@NotNull String reason) {
        return new PointState(definition, storage, reason, sqlConfig);
    }

}
