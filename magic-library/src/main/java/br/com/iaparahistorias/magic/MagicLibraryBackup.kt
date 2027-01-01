package br.com.iaparahistorias.magic

import java.io.File

/**
 * Contract for future Biblioteca Mágica backup support.
 *
 * The production schema of biblioteca_magica.db is not defined yet, so no
 * production tables or entity files are declared here. When the schema is
 * defined, implement this interface to serialize/restore its data through the
 * same versioned archive format used for Criar Histórias.
 *
 * Scope names reserved in backup manifests: "magic-library".
 */
interface MagicLibraryBackup {

    /** Scope identifier used inside the backup manifest. */
    val scope: String get() = "magic-library"

    /** True when the library database exists and contains data worth backing up. */
    fun hasContent(databaseFile: File): Boolean

    /**
     * Writes a portable representation of the library into [dest] using the
     * shared backup format. Implementations must not include credentials.
     */
    fun export(databaseFile: File, dest: File)

    /**
     * Validates a previously exported payload without touching live data.
     * Returns true when the payload is restorable.
     */
    fun validate(payload: File): Boolean

    /**
     * Restores library data from [payload]. Must be atomic: on failure the
     * database must remain in its previous state.
     */
    fun restore(databaseFile: File, payload: File)
}
