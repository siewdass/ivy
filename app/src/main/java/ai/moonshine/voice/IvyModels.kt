package ai.moonshine.voice

import android.content.Context
import java.io.File

/**
 * La descarga de modelos vive en una clase package-private de la librería.
 * Este puente está en el mismo paquete para poder reutilizarla tal cual.
 */
object IvyModels {
    fun ensure(context: Context, spec: ModelSpec, dir: File, progress: ProgressCallback?): File =
        Models.ensureOne(context, spec, dir, progress)
}
