package me.wyne.infpoints;

import me.wyne.wutils.i18n.I18n;
import me.wyne.wutils.i18n.language.replacement.Placeholder;
import me.wyne.wutils.i18n.language.replacement.TextReplacement;
import me.wyne.infpoints.api.Point;
import me.wyne.infpoints.api.transaction.TransactionRequest;
import me.wyne.infpoints.api.transaction.TransactionResult;
import me.wyne.infpoints.api.transaction.TransactionResult.Status;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class Messages {

    private Messages() {}

    public static void send(@NotNull CommandSender recipient, @NotNull String path, @NotNull TextReplacement... replacements) {
        I18n.global.accessor(recipient, path).getPlaceholderComponent(recipient, replacements).sendMessage(recipient);
    }

    // Messages about someone else resolve their placeholders with that player, so %player_name% and the
    // point placeholders describe the subject instead of whoever reads the message
    public static void sendAbout(@NotNull CommandSender recipient, @NotNull OfflinePlayer subject, @NotNull String path,
                                 @NotNull TextReplacement... replacements) {
        I18n.global.accessor(recipient, path).getPlaceholderComponent(subject, replacements).sendMessage(recipient);
    }

    public static void sendTransaction(@NotNull Point point, @NotNull TransactionRequest request, @NotNull TransactionResult result) {
        OfflinePlayer subject = Bukkit.getOfflinePlayer(request.player());
        Player player = subject.getPlayer();
        if (result.status() == Status.INSUFFICIENT_FUNDS) {
            if (player != null)
                send(player, "error-insufficient-funds", key(point));
            return;
        }
        if (result.status() != Status.SUCCESS)
            return;
        switch (request.operation()) {
            case ADD -> sendBalanceChange(player, "info-balance-add", point, result);
            case SUBTRACT -> sendBalanceChange(player, "info-balance-sub", point, result);
            case SET -> sendBalanceChange(player, "info-balance-set", point, result);
            case TRANSFER -> sendTransfer(subject, Bukkit.getOfflinePlayer(request.receiver()), point, result);
        }
    }

    private static void sendBalanceChange(@Nullable Player player, @NotNull String path, @NotNull Point point, @NotNull TransactionResult result) {
        if (player != null)
            send(player, path, key(point), amount(point, result.amount()));
    }

    private static void sendTransfer(@NotNull OfflinePlayer sender, @NotNull OfflinePlayer receiver, @NotNull Point point, @NotNull TransactionResult result) {
        if (sender.getPlayer() != null)
            sendAbout(sender.getPlayer(), receiver, "success-point-pay", key(point), amount(point, result.amount()), playerName(receiver));
        if (receiver.getPlayer() != null)
            sendAbout(receiver.getPlayer(), sender, "info-point-receive", key(point), amount(point, result.amount()), playerName(sender));
    }

    public static @NotNull String format(@NotNull Point point, double amount) {
        return point.getVisualConfig().decimalFormat().format(amount);
    }

    public static @NotNull String name(@NotNull OfflinePlayer player) {
        String name = player.getName();
        return name != null ? name : player.getUniqueId().toString();
    }

    public static @NotNull TextReplacement key(@NotNull Point point) {
        return Placeholder.replace("key", point.getKey());
    }

    public static @NotNull TextReplacement amount(@NotNull Point point, double amount) {
        return Placeholder.replace("amount", format(point, amount));
    }

    public static @NotNull TextReplacement balance(@NotNull Point point, double balance) {
        return Placeholder.replace("balance", format(point, balance));
    }

    public static @NotNull TextReplacement playerName(@NotNull OfflinePlayer player) {
        return Placeholder.replace("player-name", name(player));
    }

}
