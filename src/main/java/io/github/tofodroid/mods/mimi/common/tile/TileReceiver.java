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

    // Receiver-only remap: map the standard 88 incoming piano notes
    // (A0 through C8) onto all 88 destination piano notes, grouped by
    // note name and then ascending octave:
    // A0-A7, A#0-A#7, B0-B7, C1-C8, C#1-C#7, ... G#1-G#7.
    // Enharmonic spellings share one MIDI note (for example B#0 == C1).
    private static final int FIRST_PIANO_MIDI_NOTE = 21; // A0
    private static final int LAST_PIANO_MIDI_NOTE = 108; // C8
    private static final int[] RECEIVER_NOTE_MAP = {
        // A0 through A7
        21, 33, 45, 57, 69, 81, 93, 105,
        // A#0 through A#7
        22, 34, 46, 58, 70, 82, 94, 106,
        // B0 through B7
        23, 35, 47, 59, 71, 83, 95, 107,
        // C1 through C8
        24, 36, 48, 60, 72, 84, 96, 108,
        // C#1 through C#7
        25, 37, 49, 61, 73, 85, 97,
        // D1 through D7
        26, 38, 50, 62, 74, 86, 98,
        // D#1 through D#7
        27, 39, 51, 63, 75, 87, 99,
        // E1 through E7
        28, 40, 52, 64, 76, 88, 100,
        // F1 through F7
        29, 41, 53, 65, 77, 89, 101,
        // F#1 through F#7
        30, 42, 54, 66, 78, 90, 102,
        // G1 through G7
        31, 43, 55, 67, 79, 91, 103,
        // G#1 through G#7
        32, 44, 56, 68, 80, 92, 104
    };

    /**
     * Maps an incoming standard 88-key piano note to its destination key.
     * Notes outside A0-C8 are passed through unchanged.
     */
    private static Byte mapIncomingPianoNote(Byte note) {
        if(note == null || note < FIRST_PIANO_MIDI_NOTE || note > LAST_PIANO_MIDI_NOTE) {
            return note;
        }

        return Integer.valueOf(RECEIVER_NOTE_MAP[note - FIRST_PIANO_MIDI_NOTE]).byteValue();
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
        // Use the same remapped note for held-note tracking as for filtering.
        // The 88-key mapping is one-to-one, so every NOTE_OFF releases the
        // exact remapped NOTE_ON without collisions.
        Byte receiverNote = mapIncomingPianoNote(message.note);

        switch(message.type) {
            case NOTE_ON:
                this.onNoteOn(message.channel, receiverNote, message.velocity, null, message.eventTime);
                break;
            case NOTE_OFF:
                this.onNoteOff(message.channel, receiverNote, message.velocity, null, message.eventTime);
                break;
            case RESET:
                this.onReset(message.channel, null, message.eventTime);
                break;
            default: break;
        }
    }

    @Override
    public Boolean willHandleEvent(BroadcastEvent message) {
        // Match filters against the same remapped note used by doHandleEvent.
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
