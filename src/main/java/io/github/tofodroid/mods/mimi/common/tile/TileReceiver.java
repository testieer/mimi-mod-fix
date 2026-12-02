package io.github.tofodroid.mods.mimi.common.tile;

import java.util.List;
import java.util.UUID;

import io.github.tofodroid.mods.mimi.common.api.event.broadcast.BroadcastConsumerInventoryHolder;
import io.github.tofodroid.mods.mimi.common.api.event.broadcast.BroadcastEvent;
import io.github.tofodroid.mods.mimi.common.api.event.broadcast.IBroadcastConsumer;
import io.github.tofodroid.mods.mimi.server.events.broadcast.BroadcastManager;
import io.github.tofodroid.mods.mimi.util.MidiNbtDataUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

public class TileReceiver extends AConfigurableMidiPowerSourceTile implements IBroadcastConsumer {
    public static final String REGISTRY_NAME = "receiver";

    // Receiver-only remap for an 88-key MIDI input.
    // Destination sequence is A0, A1, ... A7, A#0, A#1, ... A#7.
    // Each distinct incoming semitone advances one destination; enharmonic
    // spellings (for example B#0 and C1) are the same MIDI note and therefore
    // share the same destination. After A#7, the sequence wraps to A0.
    private static final int FIRST_PIANO_MIDI_NOTE = 21; // A0
    private static final int LAST_PIANO_MIDI_NOTE = 108; // C8
    private static final int[] RECEIVER_NOTE_MAP = {
        21, 33, 45, 57, 69, 81, 93, 105, // A0 through A7
        22, 34, 46, 58, 70, 82, 94, 106  // A#0 through A#7
    };

    /**
     * Maps an incoming 88-key piano note to the receiver's A/A# key sequence.
     * Notes outside the standard 88-key range are left unchanged.
     */
    private static Byte mapIncomingPianoNote(Byte note) {
        if(note == null || note < FIRST_PIANO_MIDI_NOTE || note > LAST_PIANO_MIDI_NOTE) {
            return note;
        }

        int sequenceIndex = (note - FIRST_PIANO_MIDI_NOTE) % RECEIVER_NOTE_MAP.length;
        return Integer.valueOf(RECEIVER_NOTE_MAP[sequenceIndex]).byteValue();
    }

    protected UUID linkedId;
    protected List<Byte> enabledChannelsList;

    public TileReceiver(BlockPos pos, BlockState state) {
        super(ModTiles.RECEIVER, pos, state);
    }

    @Override
    public void tick(Level world, BlockPos pos, BlockState state) {
        super.tick(world, pos, state);
    }

    @Override
    public void cacheMidiSettings() {
        super.cacheMidiSettings();

        // Remove old consumers before changing linked ID
        if(this.hasLevel() && !this.getLevel().isClientSide) {
            BroadcastManager.removeOwnedBroadcastConsumers(this.getUUID());
        }

        this.linkedId = MidiNbtDataUtils.getMidiSource(this.getSourceStack());
        this.enabledChannelsList = MidiNbtDataUtils.getEnabledChannelsList(getSourceStack());

        if(this.hasLevel() && !this.getLevel().isClientSide) {
            BroadcastConsumerInventoryHolder holder = new BroadcastConsumerInventoryHolder(this.getUUID());
    
            if(this.getLinkedId() != null) {
                holder.putConsumer(0, this);
            }
            BroadcastManager.registerConsumers(holder);
        }
    }
    
    @Override
    public void setRemoved() {
        super.setRemoved();

        if(this.hasLevel() && !this.getLevel().isClientSide()) {
            BroadcastManager.removeOwnedBroadcastConsumers(this.getUUID());
        }
    }
 
    @Override
    public void onChunkUnloaded() {
        super.onChunkUnloaded();
    
        if(this.hasLevel() && !this.getLevel().isClientSide()) {
            BroadcastManager.removeOwnedBroadcastConsumers(this.getUUID());
        }
    }

    @Override
    public Byte getNoteGroupKey(Byte channel, Byte instrumentId) {
        return channel;
    }

    @Override
    public UUID getLinkedId() {
        return this.linkedId;
    }

    @Override
    public UUID getOwnerId() {
        return this.getUUID();
    }

    @Override
    public BlockPos getConsumePos() {
        return this.getBlockPos();
    }

    @Override
    public ResourceKey<Level> getConsumeDimension() {
        return this.getLevel().dimension();
    }

    @Override
    public List<Byte> getEnabledChannelsList() {
        return this.enabledChannelsList;
    }

    @Override
    public void tickConsumer() { /* No-op */ }

    @Override
    public void onConsumerRemoved() { /* No-op */ }

    @Override
    public void close() throws Exception {
        this.onConsumerRemoved();
    }

    @Override
    public void doHandleEvent(BroadcastEvent message) {
        switch(message.type) {
            case NOTE_ON:
                this.onNoteOn(message.channel, message.note, message.velocity, null, message.eventTime);
                break;
            case NOTE_OFF:
                this.onNoteOff(message.channel, message.note, message.velocity, null, message.eventTime);
                break;
            case RESET:
                this.onReset(message.channel, null, message.eventTime);
                break;
            default: break;
        }
    }

    @Override
    public Boolean willHandleEvent(BroadcastEvent message) {
        // Apply the remap only to filter matching. The original MIDI note is
        // still passed to onNoteOn/onNoteOff so simultaneous source notes that
        // share a mapped piano key remain independently tracked.
        Byte receiverNote = mapIncomingPianoNote(message.note);

        switch(message.type) {
            case NOTE_ON:
                return (message.note == null || MidiNbtDataUtils.isNoteFiltered(filterNote, filterOctMin, filterOctMax, invertFilterNoteOct, receiverNote));
            case NOTE_OFF:
                return this.isHeld() && (message.note == null || MidiNbtDataUtils.isNoteFiltered(filterNote, filterOctMin, filterOctMax, invertFilterNoteOct, receiverNote));
            case RESET:
                return this.isHeld();
            default:
                return false;
        }
    }
}
