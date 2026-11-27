/*
 * Copyright 2026 Hushfeed contributors
 * https://github.com/SysAdminDoc/hushfeed
 */
package app.morphe.patches.pinedrama.interaction.captions

import app.morphe.patcher.patch.PatchException
import app.morphe.patches.pinedrama.misc.extension.sharedExtensionPatch
import app.morphe.patches.pinedrama.misc.settings.configurableBytecodePatch as bytecodePatch
import app.morphe.patches.pinedrama.misc.settings.registerForBuildDetails
import app.morphe.patches.pinedrama.misc.settings.settingsPatch
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.util.findMutableMethodOf
import app.morphe.util.getReference
import app.morphe.util.returnEarly
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference

private const val WHAT = "Stop dubbing"
private const val AUTO_DUBBING_CONFIG = "Lcom/ss/android/ugc/playerkit/model/AutoDubbingConfig;"

/**
 * Turns PineDrama's dubbing off at the configuration read that turns it on, so every video keeps
 * its own audio. Subtitles are untouched: a translated subtitle still shows over the sound.
 *
 * <p>PineDrama gates dubbing on the server's auto-dubbing configuration, and the playback
 * decision asks for it as its first instruction: a no there returns "no dub" before the decision
 * looks at anything else. This patch answers that one question no, everywhere.
 *
 * <p>The gate is recognised by what it returns rather than by name: it is the no-argument
 * boolean that casts its answer to [AUTO_DUBBING_CONFIG]. Dubbing's commercial sibling and the
 * captions master switch are asked alongside it in the same decision and answer plain booleans,
 * so neither is touched and subtitles keep working.
 *
 * <p>Rewriting the gate's own body, rather than the decision's, keeps clear of the subtitle and
 * dub preference patch, which rewrites that decision by instruction index: this patch moves none
 * of those indices, so the two can be applied in either order.
 *
 * <p>Left out of the default selection, since it changes what you hear and has no switch to undo
 * it. Select it in Morphe Manager.
 */
@Suppress("unused")
val stopDubbingPatch = bytecodePatch(
    name = "Stop dubbing",
    description = "Plays every video in its own language instead of an AI dub, whatever " +
        "PineDrama's app language is. Subtitles are not affected, so a translated subtitle " +
        "still shows. Select it to apply it; it has no switch.",
) {
    category("Playback")
    // Only so Build details can list it: the patch runs no extension code of its own.
    dependsOn(settingsPatch, sharedExtensionPatch)
    compatibleWith(*AppCompatibilities.pineDrama())

    execute {
        // The decision the app's own log line names. Its first instruction asks for the
        // configuration that turns dubbing on, which is the one question this patch answers no.
        val user = DubDecisionUserFingerprint.method
        val wanted = staticFromVideo(user.implementation!!.instructions, user.returnType)
        val decision = mutableClassDefBy(wanted.definingClass).findMutableMethodOf(wanted)

        val gate = decision.implementation?.instructions?.firstOrNull { instruction ->
            instruction.opcode == Opcode.INVOKE_STATIC &&
                (instruction as ReferenceInstruction).getReference<MethodReference>()?.let { call ->
                    call.parameterTypes.isEmpty() && call.returnType == "Z"
                } == true
        }?.let { (it as ReferenceInstruction).getReference<MethodReference>() }
            ?: throw PatchException("$WHAT: the dubbing decision no longer asks for its config.")

        val reader = mutableClassDefBy(gate.definingClass).findMutableMethodOf(gate)
        val readsConfig = reader.implementation?.instructions?.any { instruction ->
            instruction.opcode == Opcode.CHECK_CAST &&
                (instruction as ReferenceInstruction).getReference<TypeReference>()?.type == AUTO_DUBBING_CONFIG
        } == true
        if (!readsConfig) {
            throw PatchException(
                "$WHAT: ${gate.definingClass}->${gate.name} no longer reads the dubbing config, " +
                    "so answering it would change more than dubbing.",
            )
        }

        // The gate's own body: the decision's instruction indices are left exactly as they were
        // for the patch that reads them by index.
        reader.returnEarly(false)

        registerForBuildDetails("enableStopDubbing")
    }
}
