package com.atsukimc.anticrash.mixin;

import com.atsukimc.anticrash.AntiCrashController;
import com.atsukimc.anticrash.AntiCrashMod;
import com.atsukimc.anticrash.network.RecoveryInteractions;
import com.atsukimc.anticrash.command.RecoveryCommandPolicy;
import com.atsukimc.anticrash.util.VersionLevels;

import net.minecraft.world.item.BlockItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.level.ServerPlayer;

//? if <=1.18.2 {
/*import net.minecraft.network.protocol.game.ClientboundBlockBreakAckPacket;
*///?} else {
import net.minecraft.network.protocol.game.ClientboundBlockChangedAckPacket;
//?}
//? if <=1.21.11 {
/*import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.phys.Vec3;
*///?} else {
import net.minecraft.network.protocol.game.ServerboundChangeDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundClientCommandPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClosePacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundLockDifficultyPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerAbilitiesPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSelectTradePacket;
import net.minecraft.network.protocol.game.ServerboundSetCreativeModeSlotPacket;
import net.minecraft.network.protocol.game.ServerboundTeleportToEntityPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.inventory.ContainerInput;
//?}

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Packet-level recovery lock. Keepalive and read-only protocol traffic are not intercepted.
 *
 * <p>Only an operator-controlled recovery freeze refuses packets here, and every refusal is
 * answered so the client can undo its prediction. A checkpoint never refuses anything: its packets
 * wait in the held server task queue (see MinecraftServerMixin) and run once the cut is taken.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class ServerPlayNetworkHandlerMixin {
    private AntiCrashController anticrash$controller() {
        return AntiCrashMod.controller();
    }

    private ServerPlayer anticrash$player() {
        return ((ServerGamePacketListenerImpl) (Object) this).player;
    }

    private boolean anticrash$frozen() {
        AntiCrashController controller = anticrash$controller();
        return controller != null && controller.isRecoveryFrozen();
    }

    private ServerGamePacketListenerImpl anticrash$handler() {
        return (ServerGamePacketListenerImpl) (Object) this;
    }

    /** Runs on the server thread; malformed input must not throw from an unwrapped task. */

    //? if >=1.19 {
    private void anticrash$ackPrediction(int sequence) {
        if (sequence < 0) {
            anticrash$handler()
                    .disconnect(
                            net.minecraft.network.chat.Component.translatable(
                                    "multiplayer.disconnect.invalid_packet"));

        } else {
            anticrash$handler().ackBlockChangesUpTo(sequence);
        }
    }

    //?}

    /**
     * Answers a refused interaction the way Vanilla does.
     *
     * <p>Minecraft never drops a block or inventory action silently: {@code handlePlayerAction}
     * always replies with {@link ClientboundBlockChangedAckPacket}, {@code handleUseItemOn}
     * re-sends the two affected block states, and {@code handleContainerClick} calls
     * {@link AbstractContainerMenu#sendAllDataToRemote()}. The client needs that answer to undo the
     * change it already predicted locally. Cancelling the packet at HEAD skipped every one of those
     * replies, so a block mined or placed during a checkpoint barrier or a recovery freeze stayed
     * on the client forever as a ghost block.
     *
     * <p>A HEAD injection also runs on the Netty thread, before Minecraft moves the packet to the
     * server thread, so the world must only be read from inside the scheduled task.
     */
    private void anticrash$resyncBlocks(BlockPos first, BlockPos second) {
        ServerPlayer player = anticrash$player();

        if (player == null) return;

        VersionLevels.server(player)
                .execute(() -> {
                    anticrash$handler()
                            .send(
                                    new ClientboundBlockUpdatePacket(
                                            VersionLevels.level(player), first));

                    if (second != null) {
                        anticrash$handler()
                                .send(
                                        new ClientboundBlockUpdatePacket(
                                                VersionLevels.level(player), second));
                    }
                });
    }

    /** Tells the client the mining action was not approved so it restores the block it removed. */
    private void anticrash$resyncBlockBreak(ServerboundPlayerActionPacket packet) {
        ServerPlayer player = anticrash$player();

        if (player == null) return;
        BlockPos pos = packet.getPos();

        //? if <=1.18.2 {
        /*ServerboundPlayerActionPacket.Action action = packet.getAction();

        VersionLevels.server(player)
                .execute(() ->
                        anticrash$handler()
                                .send(
                                        new ClientboundBlockBreakAckPacket(
                                                pos,
                                                VersionLevels.level(player).getBlockState(pos),
                                                action,
                                                false,
                                                "AntiCrash freeze")));
        *///?} else {
        VersionLevels.server(player)
                .execute(() -> {
                    // 1.19 replaced per-block approvals with a cumulative prediction sequence ACK.
                    anticrash$handler()
                            .send(
                                    new ClientboundBlockUpdatePacket(
                                            VersionLevels.level(player), pos));

                    anticrash$ackPrediction(packet.getSequence());
                });
        //?}

    }

    /** Re-sends the authoritative ability flags after a refused toggle. */
    private void anticrash$resyncAbilities() {
        ServerPlayer player = anticrash$player();

        if (player == null) return;

        VersionLevels.server(player).execute(player::onUpdateAbilities);
    }

    /** Restores the client's predicted inventory, cursor stack and container contents. */
    private void anticrash$resyncInventory() {
        ServerPlayer player = anticrash$player();

        if (player == null) return;

        VersionLevels.server(player)
                .execute(() -> {
                    AbstractContainerMenu handler = player.containerMenu;

                    if (handler != null) handler.sendAllDataToRemote();
                });
    }

    /** Records a mutation only when the controller exists, matching the freeze checks above. */
    private void anticrash$record(
            String type,
            ServerPlayer player,
            String source,
            String destination,
            BlockPos position,
            ItemStack stack) {
        // Mutation packets pass this HEAD injection twice: on the network thread and again
        // after Minecraft re-queues them to the server thread. Record only the authoritative pass.

        if (player == null || !VersionLevels.server(player).isSameThread()) return;
        AntiCrashController controller = anticrash$controller();
        if (controller != null)
            controller.recordTransaction(type, player, source, destination, position, stack);
    }

    /**
     * Stops the player's own tick while a checkpoint holds the world at its cut.
     *
     * <p>The connection tick runs from MinecraftServer#tick, outside the frozen world tick, and
     * {@code doTick} moves, damages and feeds the player and picks up items. Letting it run
     * would change the world after the cut; its packets are already waiting in the held task queue.
     * Pausing it keeps the whole barrier equivalent to a single long server tick, which is also
     * what Vanilla's movement checks expect when the queued packets are processed.
     */
    @Inject(method = "tick", at = @At("HEAD"), cancellable = true)
    private void anticrash$holdPlayerTick(CallbackInfo info) {
        AntiCrashController controller = anticrash$controller();
        if (controller != null && controller.holdsServerTasks()) info.cancel();
    }

    // Consume only after Vanilla has validated the signature, unpacked the chain and
    // processed
    // ACKs.

    //? if <=1.19 {
    /*@Inject(
            method = "handleChat(Lnet/minecraft/network/protocol/game/ServerboundChatPacket;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void anticrash$chat(ServerboundChatPacket packet, CallbackInfo info) {
    *///?} else {
    @Inject(method = "broadcastChatMessage", at = @At("HEAD"), cancellable = true)
    private void anticrash$chat(
            net.minecraft.network.chat.PlayerChatMessage packet, CallbackInfo info) {
    //?}
        AntiCrashController controller = anticrash$controller();

        //? if <=1.19 {
        /*String message = packet.getMessage();
        *///?} else if <=1.19.2 {
        /*String message = packet.signedContent().plain();
        *///?} else {
        String message = packet.signedContent();
        //?}

        if (controller != null
                && controller.isRecoveryAnswerCandidate(anticrash$player(), message)) {
            // Plain chat is handled on the network thread. Answering schedules a restore and
            // stops the server, which must happen on the server thread like /ac y does.
            info.cancel();

            ServerPlayer player = anticrash$player();

            VersionLevels.server(player)
                    .execute(() -> controller.answerRecoveryFromChat(player, message));
            return;
        }
        // A checkpoint barrier needs no filter here: a command reaches the world only through the
        // server task queue, which the barrier holds until its cut is taken.
        if (!anticrash$frozen()) return;
        var lock = controller.config().recovery.lock;
        if ((message.startsWith("/") && !RecoveryCommandPolicy.allowed(message, lock.allowCommands))
                || (!message.startsWith("/") && !lock.allowChat)) info.cancel();
    }

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void anticrash$move(ServerboundMovePlayerPacket packet, CallbackInfo info) {
        if (!anticrash$frozen()) return;
        var lock = anticrash$controller().config().recovery.lock;

        if ((packet.hasPosition() && !lock.allowPlayerMovement)
                || (packet.hasRotation() && !lock.allowPlayerLook)) info.cancel();
    }

    //? if <=1.21.5 {
    /*@Inject(method = "handlePlayerInput", at = @At("HEAD"), cancellable = true)
    private void anticrash$input(ServerboundPlayerInputPacket packet, CallbackInfo info) {
    *///?} else {
    @Inject(
            method = "handlePlayerInput",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$input(ServerboundPlayerInputPacket packet, CallbackInfo info) {
    //?}
        if (!anticrash$frozen()) return;
        var lock = anticrash$controller().config().recovery.lock;

        //? if <=1.21.1 {
        /*if ((packet.isShiftKeyDown() && !lock.allowSneak)
                || (!lock.allowPlayerMovement
                        && (packet.getZza() != 0 || packet.getXxa() != 0 || packet.isJumping())))
            info.cancel();
        *///?} else if <=1.21.5 {
        /*var input = packet.input();

        if ((input.shift() && !lock.allowSneak)
                || (!lock.allowPlayerMovement
                        && (input.forward()
                                || input.backward()
                                || input.left()
                                || input.right()
                                || input.jump()))) info.cancel();
        *///?} else {
        var input = packet.input();

        if (!com.atsukimc.anticrash.integration.carpet.PlayerInputCodec.allowedDuringFreeze(
                anticrash$player().getLastClientInput(),
                input,
                lock.allowPlayerMovement,
                lock.allowSneak)) info.cancel();
        //?}
    }

    @Inject(method = "handleMoveVehicle", at = @At("HEAD"), cancellable = true)
    private void anticrash$vehicleMove(ServerboundMoveVehiclePacket packet, CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowPlayerMovement)
            info.cancel();
    }

    @Inject(method = "handlePlayerAction", at = @At("HEAD"), cancellable = true)
    private void anticrash$action(ServerboundPlayerActionPacket packet, CallbackInfo info) {
        var action = packet.getAction();

        boolean block =
                action == ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK
                        || action == ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK
                        || action == ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK;

        boolean drop =
                action == ServerboundPlayerActionPacket.Action.DROP_ITEM
                        || action == ServerboundPlayerActionPacket.Action.DROP_ALL_ITEMS;

        boolean use =
                action == ServerboundPlayerActionPacket.Action.RELEASE_USE_ITEM
                        || action == ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND;

        AntiCrashController controller = anticrash$controller();
        boolean refused = false;
        if (anticrash$frozen()) {
            var lock = controller.config().recovery.lock;
            refused =
                    (block && !lock.allowBlockBreak)
                            || (drop && !lock.allowItemDrop)
                            || (use && !lock.allowItemUse);
        }
        if (refused) {
            info.cancel();
            if (block) anticrash$resyncBlockBreak(packet);
            else anticrash$resyncInventory();
            return;
        }
        // Actual block breaks are recorded at ServerPlayerGameMode.destroyBlock.
        if (drop)
            anticrash$record(
                    "ITEM_DROP",
                    anticrash$player(),
                    "player",
                    "world",
                    packet.getPos(),
                    anticrash$player().getMainHandItem());
    }

    @Inject(method = "handleUseItemOn", at = @At("HEAD"), cancellable = true)
    private void anticrash$blockInteract(ServerboundUseItemOnPacket packet, CallbackInfo info) {
        ServerPlayer player = anticrash$player();

        //? if <=26.2 {
        /*BlockPos pos = packet.getHitResult().getBlockPos();
        BlockPos placement = pos.relative(packet.getHitResult().getDirection());
        AntiCrashController controller = anticrash$controller();
        boolean place = player.getItemInHand(packet.getHand()).getItem() instanceof BlockItem;
        *///?} else {
        BlockPos pos = packet.hitResult().getBlockPos();
        BlockPos placement = pos.relative(packet.hitResult().getDirection());
        AntiCrashController controller = anticrash$controller();
        boolean place = player.getItemInHand(packet.hand()).getItem() instanceof BlockItem;
        //?}

        if (anticrash$frozen()) {
            var lock = controller.config().recovery.lock;
            boolean refused = place ? !lock.allowBlockPlace : !lock.allowItemUse;
            if (!refused && !lock.allowContainerInteraction) {
                // Only a container changes the outcome here, and identifying one reads the world.
                // That read is safe only once Minecraft has moved this packet to the server thread,
                // so let the packet through and decide again on that second pass.

                if (Thread.currentThread() != VersionLevels.server(player).getRunningThread())
                    return;

                var level = VersionLevels.level(player);
                // Workstations can open a menu without a block entity. Ender chests
                // create their menu in the use handler instead of exposing a provider.
                refused =
                        !level.hasChunkAt(pos)
                                || level.getBlockState(pos).getMenuProvider(level, pos) != null
                                || level.getBlockState(pos).getBlock()
                                        instanceof net.minecraft.world.level.block.EnderChestBlock
                                || level.getBlockEntity(pos)
                                        instanceof net.minecraft.world.Container;
            }
            if (refused) {
                info.cancel();
                anticrash$resyncBlocks(pos, placement);

                //? if (>=1.19 && <=26.2) {
                /*VersionLevels.server(player)
                        .execute(() -> anticrash$ackPrediction(packet.getSequence()));
                *///?} else if >=26.3 {
                VersionLevels.server(player)
                        .execute(() -> anticrash$ackPrediction(packet.sequence()));
                //?}

                anticrash$resyncInventory();
                return;
            }
        }

        //? if <=26.2 {
        /*anticrash$record(
                place ? "BLOCK_PLACE" : "ITEM_USE",
                player,
                "player",
                "world",
                pos,
                player.getItemInHand(packet.getHand()));
        *///?} else {
        anticrash$record(
                place ? "BLOCK_PLACE" : "ITEM_USE",
                player,
                "player",
                "world",
                pos,
                player.getItemInHand(packet.hand()));
        //?}

    }

    @Inject(method = "handleUseItem", at = @At("HEAD"), cancellable = true)
    private void anticrash$itemInteract(ServerboundUseItemPacket packet, CallbackInfo info) {
        if (anticrash$frozen() && !anticrash$controller().config().recovery.lock.allowItemUse) {
            info.cancel();
            anticrash$resyncInventory();

            //? if (>=1.19 && <=26.2) {
            /*ServerPlayer player = anticrash$player();
            VersionLevels.server(player)
                    .execute(() -> anticrash$ackPrediction(packet.getSequence()));
            *///?} else if >=26.3 {
            ServerPlayer player = anticrash$player();
            VersionLevels.server(player).execute(() -> anticrash$ackPrediction(packet.sequence()));
            //?}

            return;
        }

        //? if <=26.2 {
        /*anticrash$record(
                "ITEM_USE",
                anticrash$player(),
                "player",
                "world",
                null,
                anticrash$player().getItemInHand(packet.getHand()));
        *///?} else {
        anticrash$record(
                "ITEM_USE",
                anticrash$player(),
                "player",
                "world",
                null,
                anticrash$player().getItemInHand(packet.hand()));
        //?}

    }

    //? if <=1.21.11 {
    /*@Inject(method = "handleInteract", at = @At("HEAD"), cancellable = true)
    private void anticrash$entityInteract(ServerboundInteractPacket packet, CallbackInfo info) {
    *///?} else {
    @Inject(
            method = "handleInteract",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$entityInteract(ServerboundInteractPacket packet, CallbackInfo info) {
    //?}

        //? if <=1.21.11 {
        /*boolean attack = anticrash$entityActionIsAttack(packet);
        *///?}

        if (anticrash$frozen()) {
            var lock = anticrash$controller().config().recovery.lock;

            //? if <=1.21.11 {
            /*if ((attack && !lock.allowEntityAttack) || (!attack && !lock.allowEntityInteract)) {
            *///?} else {
            if (!lock.allowEntityInteract) {
            //?}
                info.cancel();
                anticrash$resyncInventory();
                return;
            }
        }

        //? if <=1.21.11 {
        /*anticrash$record(
                attack ? "ENTITY_ATTACK" : "ENTITY_INTERACT",
                anticrash$player(),
                "player",
                "entity",
                null,
                anticrash$player().getMainHandItem());
        *///?} else {
        anticrash$record(
                "ENTITY_INTERACT",
                anticrash$player(),
                "player",
                "entity",
                null,
                anticrash$player().getMainHandItem());
        //?}
    }

    // 26.1 has a separate attack packet. Cancelling only Interact no longer prevents attacks.

    //? if >=26.1 {
    @Inject(
            method = "handleAttack",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$entityAttack(ServerboundAttackPacket packet, CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowEntityAttack) {
            info.cancel();

            anticrash$resyncInventory();

            return;
        }

        anticrash$record(
                "ENTITY_ATTACK",
                anticrash$player(),
                "player",
                "entity",
                null,
                anticrash$player().getMainHandItem());
    }

    //?}

    //? if <=1.21.4 {
    /*@Inject(method = "handleContainerClick", at = @At("HEAD"), cancellable = true)
    private void anticrash$click(ServerboundContainerClickPacket packet, CallbackInfo info) {
    *///?} else {
    @Inject(
            method = "handleContainerClick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$click(ServerboundContainerClickPacket packet, CallbackInfo info) {
    //?}

        //? if <=1.21.4 {
        /*var action = packet.getClickType();
        boolean drop =
                RecoveryInteractions.dropsItem(
                        action == ClickType.THROW,
                        action == ClickType.PICKUP || action == ClickType.QUICK_MOVE,
                        packet.getSlotNum());
        *///?} else if <=1.21.11 {
        /*var action = packet.clickType();
        boolean drop =
                RecoveryInteractions.dropsItem(
                        action == ClickType.THROW,
                        action == ClickType.PICKUP || action == ClickType.QUICK_MOVE,
                        packet.slotNum());
        *///?} else {
        var action = packet.containerInput();
        boolean drop =
                RecoveryInteractions.dropsItem(
                        action == ContainerInput.THROW,
                        action == ContainerInput.PICKUP || action == ContainerInput.QUICK_MOVE,
                        packet.slotNum());
        //?}

        if (anticrash$frozen()) {
            var lock = anticrash$controller().config().recovery.lock;

            if (!RecoveryInteractions.allowClick(lock, drop)) {
                info.cancel();

                anticrash$resyncInventory();

                return;
            }
        }

        //? if <=1.21.4 {
        /*anticrash$record(
                drop ? "ITEM_DROP" : "CONTAINER_INTERACTION",
                anticrash$player(),
                "player",
                "container",
                null,
                packet.getCarriedItem());
        *///?} else {
        // The packet now contains hashes, not trusted ItemStacks. Log the server-owned cursor.
        anticrash$record(
                drop ? "ITEM_DROP" : "CONTAINER_INTERACTION",
                anticrash$player(),
                "player",
                "container",
                null,
                anticrash$player().containerMenu.getCarried());
        //?}
    }

    @Inject(method = "handleSetCreativeModeSlot", at = @At("HEAD"), cancellable = true)
    private void anticrash$creative(
            ServerboundSetCreativeModeSlotPacket packet, CallbackInfo info) {
        //? if <=1.20.4 {
        /*boolean drop = packet.getSlotNum() < 0;
        *///?} else {
        boolean drop = packet.slotNum() < 0;
        //?}

        if (anticrash$frozen()) {
            var lock = anticrash$controller().config().recovery.lock;

            if ((drop && !lock.allowItemDrop) || (!drop && !lock.allowContainerInteraction)) {
                info.cancel();

                anticrash$resyncInventory();

                return;
            }
        }

        //? if <=1.20.4 {
        /*anticrash$record(
                drop ? "ITEM_DROP" : "CREATIVE_INVENTORY",
                anticrash$player(),
                "player",
                drop ? "world" : "inventory",
                null,
                packet.getItem());
        *///?} else {
        anticrash$record(
                drop ? "ITEM_DROP" : "CREATIVE_INVENTORY",
                anticrash$player(),
                "player",
                drop ? "world" : "inventory",
                null,
                packet.itemStack());
        //?}
    }

    @Inject(method = "handleContainerClose", at = @At("HEAD"), cancellable = true)
    private void anticrash$closeScreen(ServerboundContainerClosePacket packet, CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowContainerInteraction) {
            info.cancel();
            anticrash$resyncInventory();
            return;
        }

        anticrash$record(
                "CONTAINER_CLOSE",
                anticrash$player(),
                "container",
                "player",
                null,
                anticrash$player().getMainHandItem());
    }

    @Inject(method = "handleSelectTrade", at = @At("HEAD"), cancellable = true)
    private void anticrash$merchant(ServerboundSelectTradePacket packet, CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowContainerInteraction) {
            info.cancel();
            anticrash$resyncInventory();
            return;
        }

        anticrash$record(
                "MERCHANT_SELECTION",
                anticrash$player(),
                "player",
                "merchant",
                null,
                anticrash$player().getMainHandItem());
    }

    //? if <=1.21.3 {
    /*@Inject(method = "handlePickItem", at = @At("HEAD"), cancellable = true)
    private void anticrash$pickInventory(ServerboundPickItemPacket packet, CallbackInfo info) {
    *///?} else {
    @Inject(
            method = "handlePickItemFromBlock",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$pickBlock(ServerboundPickItemFromBlockPacket packet, CallbackInfo info) {
        anticrash$pickInventory(info);
    }

    @Inject(
            method = "handlePickItemFromEntity",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;Lnet/minecraft/server/level/ServerLevel;)V",
                            shift = At.Shift.AFTER),
            cancellable = true)
    private void anticrash$pickEntity(
            ServerboundPickItemFromEntityPacket packet, CallbackInfo info) {
        anticrash$pickInventory(info);
    }

    private void anticrash$pickInventory(CallbackInfo info) {
    //?}
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowContainerInteraction) {
            info.cancel();
            anticrash$resyncInventory();
            return;
        }

        anticrash$record(
                "INVENTORY_PICK",
                anticrash$player(),
                "inventory",
                "hotbar",
                null,
                anticrash$player().getMainHandItem());
    }

    @Inject(method = "handleTeleportToEntityPacket", at = @At("HEAD"), cancellable = true)
    private void anticrash$spectator(ServerboundTeleportToEntityPacket packet, CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowPlayerMovement)
            info.cancel();
    }

    @Inject(method = "handleClientCommand", at = @At("HEAD"), cancellable = true)
    private void anticrash$status(ServerboundClientCommandPacket packet, CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handlePlayerAbilities", at = @At("HEAD"), cancellable = true)
    private void anticrash$abilities(ServerboundPlayerAbilitiesPacket packet, CallbackInfo info) {
        // Vanilla only copies the client's flying flag onto the player here. Dropping it left the
        // server-side abilities.flying stale, which is exactly the flag Carpet's creativeNoClip
        // reads, so only the explicit recovery lock refuses it (and then re-sends the flags).
        if (!anticrash$frozen()) return;
        if (!anticrash$controller().config().recovery.lock.allowPlayerMovement) {
            info.cancel();
            anticrash$resyncAbilities();
        }
    }

    @Inject(method = "handleChangeDifficulty", at = @At("HEAD"), cancellable = true)
    private void anticrash$difficulty(ServerboundChangeDifficultyPacket packet, CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleLockDifficulty", at = @At("HEAD"), cancellable = true)
    private void anticrash$difficultyLock(
            ServerboundLockDifficultyPacket packet, CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleSetCommandBlock", at = @At("HEAD"), cancellable = true)
    private void anticrash$commandBlock(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleSetCommandMinecart", at = @At("HEAD"), cancellable = true)
    private void anticrash$commandBlockMinecart(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleSetBeaconPacket", at = @At("HEAD"), cancellable = true)
    private void anticrash$beacon(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleSetStructureBlock", at = @At("HEAD"), cancellable = true)
    private void anticrash$structure(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleSetJigsawBlock", at = @At("HEAD"), cancellable = true)
    private void anticrash$jigsaw(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleJigsawGenerate", at = @At("HEAD"), cancellable = true)
    private void anticrash$jigsawGenerate(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleEditBook", at = @At("HEAD"), cancellable = true)
    private void anticrash$book(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handleRenameItem", at = @At("HEAD"), cancellable = true)
    private void anticrash$rename(CallbackInfo info) {
        if (anticrash$frozen()) {
            info.cancel();
            anticrash$resyncInventory();
        }
    }

    @Inject(method = "handleSignUpdate", at = @At("HEAD"), cancellable = true)
    private void anticrash$sign(CallbackInfo info) {
        if (anticrash$frozen()) info.cancel();
    }

    @Inject(method = "handlePlaceRecipe", at = @At("HEAD"), cancellable = true)
    private void anticrash$craft(CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowContainerInteraction) {
            info.cancel();
            anticrash$resyncInventory();
        }
    }

    @Inject(method = "handleContainerButtonClick", at = @At("HEAD"), cancellable = true)
    private void anticrash$button(CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowContainerInteraction) {
            info.cancel();
            anticrash$resyncInventory();
        }
    }

    @Inject(method = "handlePlayerCommand", at = @At("HEAD"), cancellable = true)
    private void anticrash$clientCommand(ServerboundPlayerCommandPacket packet, CallbackInfo info) {
        if (!anticrash$frozen()) return;
        var lock = anticrash$controller().config().recovery.lock;

        boolean allowed =
                switch (packet.getAction()) {
                    //? if <=1.21.5 {
                    /*case PRESS_SHIFT_KEY, RELEASE_SHIFT_KEY -> lock.allowSneak;
                    *///?}
                    case START_SPRINTING,
                            STOP_SPRINTING,
                            START_RIDING_JUMP,
                            STOP_RIDING_JUMP,
                            START_FALL_FLYING ->
                            lock.allowPlayerMovement;
                    case OPEN_INVENTORY -> lock.allowContainerInteraction;
                    case STOP_SLEEPING -> false;
                };
        if (!allowed) info.cancel();
    }

    @Inject(method = "handlePaddleBoat", at = @At("HEAD"), cancellable = true)
    private void anticrash$boatPaddle(CallbackInfo info) {
        if (anticrash$frozen()
                && !anticrash$controller().config().recovery.lock.allowPlayerMovement)
            info.cancel();
    }

    //? if <=1.20.1 {
    /*/^*
     * Mod payloads are not handled while recovery is frozen, but they are not thrown away either:
     * handshakes pass at once and the rest is delivered after the start; see DeferredPayloads.
     ^/
    @Inject(method = "handleCustomPayload", at = @At("HEAD"), cancellable = true)
    private void anticrash$customPayload(ServerboundCustomPayloadPacket packet, CallbackInfo info) {
        if (!anticrash$frozen()) return;

        if (com.atsukimc.anticrash.network.DeferredPayloads.immediate(
                String.valueOf(packet.getIdentifier()))) return;

        anticrash$controller().deferCustomPayload(anticrash$handler(), packet);

        info.cancel();
    }

    *///?}

    //? if <=1.21.11 {
    /*private static boolean anticrash$entityActionIsAttack(ServerboundInteractPacket packet) {
        boolean[] attack = {false};

        packet.dispatch(
                new ServerboundInteractPacket.Handler() {
                    @Override
                    public void onInteraction(InteractionHand hand) {}

                    @Override
                    public void onInteraction(InteractionHand hand, Vec3 position) {}

                    @Override
                    public void onAttack() {
                        attack[0] = true;
                    }
                });

        return attack[0];
    }
    *///?}
}
