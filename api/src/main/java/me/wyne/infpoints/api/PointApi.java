package me.wyne.infpoints.api;

import me.wyne.infpoints.api.transaction.TransactionRequest;
import me.wyne.infpoints.api.transaction.TransactionResult;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;

/**
 * Entry point to the InfPoints API for a running server.
 * <p>
 * Obtain the active instance via {@link IPApi#getInstance()}, or through the
 * Bukkit services manager registered under this interface.
 */
public interface PointApi extends PointProvider {

    /**
     * Returns the InfPoints plugin instance.
     */
    JavaPlugin getPlugin();

    /**
     * Returns the underlying {@link PointProvider} backing this API.
     * <p>
     * This instance's own {@link PointProvider} methods delegate to it, so
     * calling them directly is equivalent.
     */
    PointProvider getPointProvider();

    /**
     * Sends the players involved in {@code request} the messages the {@code Player} overloads of {@link Point}
     * send for {@code result}: a confirmation when it was {@linkplain TransactionResult.Status#SUCCESS applied},
     * an error when the balance was {@linkplain TransactionResult.Status#INSUFFICIENT_FUNDS insufficient}, and
     * nothing for any other status. Players who are offline are skipped.
     * <p>
     * Safe to call from any thread, e.g. from a callback of {@link Point#async()}; messages are sent on the
     * server's main thread.
     *
     * @param point   the point {@code request} was applied to
     * @param request the request that was applied
     * @param result  the outcome of {@code request}
     */
    void sendTransactionMessages(@NotNull Point point, @NotNull TransactionRequest request, @NotNull TransactionResult result);

}
