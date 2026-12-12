package me.wyne.infpoints.point;

import me.wyne.infpoints.api.PointStorageType;
import me.wyne.infpoints.api.config.CommandConfig;
import me.wyne.infpoints.api.config.PointConfig;
import me.wyne.infpoints.api.config.VisualConfig;
import me.wyne.infpoints.api.transaction.TransactionRequest.Operation;
import me.wyne.infpoints.storage.Mutation;
import me.wyne.infpoints.storage.SqlConnectionConfig;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.util.List;
import java.util.UUID;

public final class TestPoints {

    private TestPoints() {}

    public static PointDefinition definition(String key, PointStorageType type, double defaultBalance, int decimals) {
        return definition(key, type, defaultBalance, decimals, null);
    }

    public static PointDefinition definition(String key, PointStorageType type, double defaultBalance, int decimals,
                                             @Nullable SqlConnectionConfig sqlConfig) {
        return new PointDefinition(
                new PointConfig(key, type, defaultBalance, decimals),
                new VisualConfig("Coin", "Coins", "$", "&6", new DecimalFormat("#.##")),
                new CommandConfig(null, List.of(), null, List.of()),
                Amounts.toUnits(defaultBalance, decimals),
                sqlConfig
        );
    }

    public static Mutation add(UUID player, long units) {
        return new Mutation(Operation.ADD, player, null, units, null, "test", null, null);
    }

    public static Mutation subtract(UUID player, long units) {
        return new Mutation(Operation.SUBTRACT, player, null, units, null, "test", null, null);
    }

    public static Mutation set(UUID player, long units) {
        return new Mutation(Operation.SET, player, null, units, null, "test", null, null);
    }

    public static Mutation transfer(UUID sender, UUID receiver, long units) {
        return new Mutation(Operation.TRANSFER, sender, receiver, units, null, "test", null, null);
    }

    public static Mutation withKey(Mutation mutation, String idempotencyKey) {
        return new Mutation(mutation.operation(), mutation.player(), mutation.receiver(), mutation.units(), mutation.reason(),
                mutation.source(), mutation.actor(), idempotencyKey);
    }

}
