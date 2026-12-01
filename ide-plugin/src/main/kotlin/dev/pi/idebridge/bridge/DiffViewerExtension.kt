package dev.pi.idebridge.bridge

import com.intellij.diff.DiffContext
import com.intellij.diff.DiffExtension
import com.intellij.diff.FrameDiffTool
import com.intellij.diff.requests.DiffRequest
import com.intellij.diff.util.DiffUserDataKeysEx

/** Treats the right (proposed) revision as local so it stays editable in the diff. */
class DiffViewerExtension : DiffExtension() {
    override fun onViewerCreated(viewer: FrameDiffTool.DiffViewer, context: DiffContext, request: DiffRequest) {
        context.putUserData(DiffUserDataKeysEx.LAST_REVISION_WITH_LOCAL, true)
    }
}