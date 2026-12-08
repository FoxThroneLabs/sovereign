package com.sovereign.app

import java.io.File
import java.util.zip.ZipFile

/**
 * Module install gate — the decision made from the ACTUAL bytes
 * about to be installed, immediately before they are handed to an
 * install path (the Module Engine, or a foreign-root flash).
 *
 * Why this exists (1.0.17): signing (1.0.15) verified a module's
 * signature and the Store SHOWED the verdict, and revocation
 * (1.0.16) blocked kill-listed releases — but nothing stopped the
 * install itself when the signature verdict was bad. An external
 * review caught that: a display is not a gate. This is the gate.
 *
 * The rules, in order:
 *  1. A release on the verified revocation list never installs,
 *     from any source. (Unchanged from 1.0.16; kept first so the
 *     ordering is explicit and tested.)
 *  2. A signature that is PRESENT but does not verify (MISMATCH)
 *     never installs, from any source. A module claiming to be a
 *     signed Sovereign module whose bytes don't check out is
 *     treated as tampered or repacked — no confirmation can
 *     override this.
 *  3. A CATALOG module installs only when its signature VERIFIES
 *     over the exact downloaded bytes. Unsigned or unverifiable
 *     catalog modules are blocked: the catalog is Sovereign's own
 *     shelf, and everything on it is expected to be signed.
 *  4. A LOCAL zip (user-picked, not from the catalog) that is
 *     unsigned or unverifiable may still install — it is the
 *     user's own file — but only after an explicit security
 *     confirmation, because module scripts run as root.
 *
 * The decision itself is a pure function of (source, signature
 * state, revoked) and is unit-tested branch by branch. Callers
 * compute the signature state from the real bytes in hand
 * (ModuleSigning.stateFor), never from a cached row verdict.
 *
 * App-side only: this gate decides whether the app hands bytes to
 * an install path. It changes nothing about the daemon or the
 * engine's execution behavior.
 */
object ModuleInstallGate {

    /** Where the bytes about to be installed came from. */
    enum class Source {
        /** Sovereign's catalog (Store row install, catalog update). */
        CATALOG,

        /** A zip the user picked from their own storage. */
        LOCAL
    }

    sealed class Decision {
        /** Hand the bytes to the install path. */
        object Allow : Decision()

        /** Do not install; [reason] is shown to the user verbatim. */
        data class Block(val reason: String) : Decision()

        /** Ask first, with the unsigned-module warning. */
        object NeedsConfirmation : Decision()
    }

    const val BLOCK_REVOKED =
        "Revoked by Sovereign — this release is on the verified kill-list and can't be installed."

    const val BLOCK_MISMATCH =
        "Signature does not match — this package is not the genuine signed module. " +
            "It may have been altered or repacked, so it can't be installed."

    const val BLOCK_CATALOG_UNVERIFIED =
        "This module's signature can't be verified, so it can't be installed. " +
            "Sovereign only installs catalog modules whose signature checks out."

    /** Title of the unsigned-module confirmation, shared by every local install path. */
    const val CONFIRM_TITLE = "Unsigned module"

    /** Body of the unsigned-module confirmation, in plain language. */
    const val CONFIRM_BODY =
        "This module is not signed by Sovereign, so there's no way to know who made it " +
            "or whether it's been altered. Installing it runs its scripts as root — full " +
            "control of your phone. Only continue if you trust where this zip came from."

    /**
     * The gate. [revoked] is the verdict of the verified revocation
     * list for this release (false when no verified list covers it);
     * [state] is the signature state computed over the exact bytes
     * about to be installed.
     */
    fun decide(source: Source, state: ModuleSigning.State, revoked: Boolean): Decision = when {
        revoked -> Decision.Block(BLOCK_REVOKED)
        state == ModuleSigning.State.MISMATCH -> Decision.Block(BLOCK_MISMATCH)
        source == Source.CATALOG -> when (state) {
            ModuleSigning.State.VERIFIED -> Decision.Allow
            else -> Decision.Block(BLOCK_CATALOG_UNVERIFIED)
        }
        else -> when (state) {
            ModuleSigning.State.VERIFIED -> Decision.Allow
            else -> Decision.NeedsConfirmation
        }
    }

    /**
     * Reads module.prop out of a module zip (top level, or inside
     * the single wrapping folder — the same two shapes the engine
     * accepts) and parses it with the engine's own parser. Null
     * when the zip can't be read or carries no module.prop. Pure
     * JVM; used by the local install paths to learn which release
     * a picked zip claims to be, so the catalog signature and the
     * revocation list can be checked against it.
     */
    fun readModuleProp(zipFile: File): Map<String, String>? {
        return try {
            ZipFile(zipFile).use { zip ->
                val entry = zip.entries().asSequence()
                    .firstOrNull {
                        it.name == "module.prop" || it.name.endsWith("/module.prop")
                    } ?: return null
                val text = zip.getInputStream(entry).bufferedReader().readText()
                ModuleEngine.parseModuleProp(text)
            }
        } catch (e: Exception) {
            null
        }
    }
}
