package io.github.tofodroid.mods.mimi.common.tile;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.HashSet;
import java.util.Set;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import io.github.tofodroid.mods.mimi.common.api.event.broadcast.BroadcastEvent;
import io.github.tofodroid.mods.mimi.common.block.AConfigurableMidiPowerSourceBlock;
import io.github.tofodroid.mods.mimi.util.ByteUtils;
import io.github.tofodroid.mods.mimi.util.MidiNbtDataUtils;
import it.unimi.dsi.fastutil.ints.Int2LongArrayMap;
import it.unimi.dsi.fastutil.ints.Int2ByteArrayMap;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;

public abstract class AConfigurableMidiPowerSourceTile extends AConfigurableMidiNoteResponsiveTile {
    public static final Integer MAX_NOTE_ON_SECONDS = 10;
    
    // Runtime data
    protected Map<Integer, Long> heldNotes = new Int2LongArrayMap();
    protected Map<Integer, Byte> heldVelocities = new Int2ByteArrayMap();
    protected List<Integer> notesToTurnOff = new ArrayList<>();
    protected Byte heldVelocity = 0;
    protected Boolean noteHeld = false;
    // Note Start attacks must be queued: a boolean can merge multiple MIDI
    // note-ons that arrive before the next Minecraft block-entity tick.
    protected Queue<Byte> pendingNoteStartVelocities = new ArrayDeque<>();
    protected Integer noteStartPulseTicksRemaining = 0;
    // Keep Note Off state across block-entity ticks so a matching Note On can
    // still be recognized as a retrigger after tickNotes() clears its work list.
    protected Set<Integer> noteOffsSinceLastOn = new HashSet<>();
    // A repeated same-pitch note can arrive less than one server tick after
    // its Note Off. Force a one-tick low edge so redstone instruments retrigger.
    protected Integer noteRetriggerOffTicksRemaining = 0;
    protected Integer offCounter = 0;

    // Config data
    protected Boolean analogMode = false;
    protected Boolean triggerHeld = false;
    protected Byte holdTicks = 0;

    public AConfigurableMidiPowerSourceTile(BlockEntityType<?> type, BlockPos pos, BlockState state) {
        this(type, pos, state, 1);
    }

    protected AConfigurableMidiPowerSourceTile(BlockEntityType<?> type, BlockPos pos, BlockState state, Integer inventorySize) {
        super(type, pos, state, inventorySize);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();

        if(!this.getLevel().isClientSide()) {
            this.offCounter = 0;
        }
    }
 
    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
    
        if(!this.getLevel().isClientSide()) {
            this.offCounter = 0;
        }
    }
    
    @Override
    protected void cacheMidiSettings() {
        super.cacheMidiSettings();
        this.setInverted(MidiNbtDataUtils.getInvertSignal(getSourceStack()));
        this.analogMode = MidiNbtDataUtils.getAnalogMode(getSourceStack());
        this.triggerHeld = !MidiNbtDataUtils.getTriggerNoteStart(getSourceStack());
        this.holdTicks = MidiNbtDataUtils.getHoldTicks(getSourceStack());
        this.noteHeld = false;
        this.clearNotes();
        this.pendingNoteStartVelocities.clear();
        this.noteStartPulseTicksRemaining = 0;
        this.noteOffsSinceLastOn.clear();
        this.noteRetriggerOffTicksRemaining = 0;
    }

    @Override
    public void execServerTick(ServerLevel world, BlockPos pos, BlockState state) {
        if(this.isBlockValid()) {
            if(this.triggerHeld) {
                if(this.noteRetriggerOffTicksRemaining > 0) {
                    this.setPower(0);
                    this.noteRetriggerOffTicksRemaining--;
                    this.offCounter = 0;
                } else {
                    Boolean shouldBePowered = this.noteHeld;

                    if(shouldBePowered) {
                        this.setPower(this.velocityToPower(this.heldVelocity));
                        this.offCounter = 0;
                    } else if(state.getValue(AConfigurableMidiPowerSourceBlock.POWER) > 0) {
                        if(this.offCounter >= (this.holdTicks-1)) {
                            this.offCounter = 0;
                            this.setPower(0);
                        } else {
                            this.offCounter++;
                        }
                    }
                }
            } else {
                this.tickNoteStartPulses();
            }
            
            this.noteHeld = tickNotes();
        }
    }

    /**
     * Emit one distinct redstone pulse for every Note Start event received.
     * Pulses are serialized so even bursts received within one Minecraft tick
     * cannot collapse into a single rising edge.
     */
    protected void tickNoteStartPulses() {
        if(this.noteStartPulseTicksRemaining > 0) {
            this.noteStartPulseTicksRemaining--;
            if(this.noteStartPulseTicksRemaining == 0) {
                this.setPower(0);
            }
            return;
        }

        Byte velocity = this.pendingNoteStartVelocities.poll();
        if(velocity != null) {
            this.setPower(this.velocityToPower(velocity));
            this.noteStartPulseTicksRemaining = Math.max(1, this.holdTicks.intValue());
        } else if(this.isPowered()) {
            this.setPower(0);
        }
    }

    public Boolean isHeld() {
        return this.triggerHeld && this.noteHeld;
    }

    public Byte getHeldVelocity() {
        return this.heldVelocity;
    }

    public Integer velocityToPower(Byte velocity) {
        int stepAmount = 8;
        int powerLevel = 15;

        if(velocity <= 0) {
            return 0;
        }

        for(int i = 120; i >= 1; i-= stepAmount) {
            if(velocity >= i) {
                return powerLevel;
            }
            powerLevel--;
            stepAmount = stepAmount == 8 ? 9 : 8;
        }
        return 0;
    }

    public Boolean isBlockValid() {
        return getBlockState().getBlock() instanceof AConfigurableMidiPowerSourceBlock;
    }

    public Boolean isPowered() {
        return getBlockState().getValue(AConfigurableMidiPowerSourceBlock.POWER) > 0;
    }

    public Boolean isInverted() {
        return getBlockState().getValue(AConfigurableMidiPowerSourceBlock.INVERTED);
    }

    public Boolean stackIsInverted() {
        return MidiNbtDataUtils.getInvertSignal(getSourceStack());
    }

    public void setInverted(Boolean inverted) {
        if(this.getBlockState().getValue(AConfigurableMidiPowerSourceBlock.INVERTED) != inverted) {
            this.getLevel().setBlockAndUpdate(
                getBlockPos(), 
                getBlockState()
                    .setValue(AConfigurableMidiPowerSourceBlock.INVERTED, inverted)
            );
            
            getLevel().updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
        }
    }

    public void setPower(Integer power) {
        if(this.getBlockState().getValue(AConfigurableMidiPowerSourceBlock.POWER) != power) {
            if(!this.isValid()) {
                return;
            }

            this.getLevel().setBlockAndUpdate(
                getBlockPos(), 
                getBlockState()
                    .setValue(AConfigurableMidiPowerSourceBlock.POWER, power)
            );
            
            getLevel().updateNeighbourForOutputSignal(worldPosition, getBlockState().getBlock());
        }
    }

    protected Byte calcHeldVelocity() {
        return this.analogMode ? this.heldVelocities.values().stream().max(Byte::compareTo).orElse(ByteUtils.ZERO) : Byte.MAX_VALUE;
    }

    protected Integer getUniqueNoteInt(Byte group, Byte note) {
        return ((group)*128 + note);
    }

    protected Boolean tickNotes() {
        if(this.triggerHeld) {
            List<Integer> notesToRemove = new ArrayList<>();
            Long nowTime = Instant.now().toEpochMilli();

            // Find notes that were turned off or held for longer than MAX_NOTE_ON_SECONDS and time out
            for(Integer noteId : this.heldNotes.keySet()) {
                if(this.notesToTurnOff.contains(noteId) || nowTime - this.heldNotes.get(noteId) >= MAX_NOTE_ON_SECONDS * 1000) {
                    notesToRemove.add(noteId);
                }
            }

            // Remove identified notes
            if(!this.notesToTurnOff.isEmpty()) {
                for(Integer noteId : notesToRemove) {
                    this.heldNotes.remove(noteId);
                    this.heldVelocities.remove(noteId);
                }
                // Re-calculate max velocity
                this.heldVelocity = this.calcHeldVelocity();
            }

            this.notesToTurnOff.clear();
            return !this.heldNotes.isEmpty();
        } else {
            this.clearNotes();
            return false;
        }
    }

    protected void clearNotes() {
        this.heldNotes.clear();
        this.heldVelocities.clear();
        this.heldVelocity = 0;
        this.notesToTurnOff.clear();
        this.noteOffsSinceLastOn.clear();
        this.noteRetriggerOffTicksRemaining = 0;
    }

    protected Boolean hasNotesOn() {
        return !this.heldNotes.isEmpty();
    }
    
    public void onNoteOn(@Nullable Byte channel, @Nonnull Byte note, @Nonnull Byte velocity, @Nullable Byte instrumentId, Long noteTime) {
        if(!this.triggerHeld) {
            this.pendingNoteStartVelocities.add(velocity);
            return;
        }

        Integer noteId = this.getUniqueNoteInt(getNoteGroupKey(channel, instrumentId), note);

        // Check for other notes that are still held before replacing this note.
        // Notes already awaiting Note Off do not prevent a same-pitch retrigger.
        Boolean hasOtherHeldNotes = this.heldNotes.keySet().stream()
            .anyMatch(heldNoteId -> !heldNoteId.equals(noteId) && !this.notesToTurnOff.contains(heldNoteId));

        Boolean wasReleased = this.noteOffsSinceLastOn.remove(noteId);
        this.notesToTurnOff.remove(noteId);
        this.heldNotes.put(noteId, Instant.now().toEpochMilli());
        this.heldVelocities.put(noteId, velocity);
        this.heldVelocity = this.calcHeldVelocity();

        // Only add a forced low tick if the output is still high. If a server
        // tick already turned it off naturally, the existing low edge is enough.
        if(wasReleased && !hasOtherHeldNotes && this.isPowered()) {
            this.noteRetriggerOffTicksRemaining = Math.max(1, this.noteRetriggerOffTicksRemaining);
        }
        this.noteHeld = true;
    }

    public void onNoteOff(@Nullable Byte channel, @Nonnull Byte note, @Nonnull Byte velocity, @Nullable Byte instrumentId, Long noteTime) {
        if(this.triggerHeld) {
            Integer noteId = this.getUniqueNoteInt(getNoteGroupKey(channel, instrumentId), note);

            // Only record releases for notes that were actually started, but do
            // not depend on noteHeld: that flag is updated by the block tick.
            if(this.heldNotes.containsKey(noteId)) {
                this.noteOffsSinceLastOn.add(noteId);
                if(!this.notesToTurnOff.contains(noteId)) {
                    this.notesToTurnOff.add(noteId);
                }
            }
        }
    }

    public void onReset(@Nullable Byte channel, @Nullable Byte instrumentId, Long noteTime) {
        if(this.triggerHeld) {
            Byte groupKey = getNoteGroupKey(channel, instrumentId);

            if(groupKey == null || (channel != null && channel == BroadcastEvent.ALL_CHANNELS)) {
                this.clearNotes();
            } else if(groupKey != null) {
                this.noteOffsSinceLastOn.removeIf(noteId -> (noteId / 128) == groupKey);
                for(Integer noteId : this.heldNotes.keySet()) {
                    if((noteId / 128) == groupKey) {
                        this.notesToTurnOff.add(noteId);
                    }
                }
            }
        }
    }

    public abstract Byte getNoteGroupKey(@Nullable Byte channel, @Nullable Byte instrumentId);
}