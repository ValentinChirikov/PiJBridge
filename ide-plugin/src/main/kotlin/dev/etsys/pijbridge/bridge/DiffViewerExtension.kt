package dev.etsys.pijbridge.bridge

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.util.DiffUserDataKeysEx
import dev.etsys.pijbridge.bridge.tools.DiffTools

/** Treats the right (proposed) revision as local so it stays editable in the diff.
 * Pi-owned requests only (tofix #22): unrelated VCS / third-party diffs are untouched. */
class DiffViewerExtension : DiffExtension() {

    companion object {
        fun isPiDiff(request: DiffRequest): Boolean = request.getUserData(DiffTools.PI_DIFF_MARKER) == true
    }

    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        if (!isPiDiff(request)) return
        context.putUserData(DiffUserDataKeysEx.LAST_REVISION_WITH_LOCAL, true)
    }
}