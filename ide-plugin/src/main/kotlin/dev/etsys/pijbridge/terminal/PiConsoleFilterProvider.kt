package dev.etsys.pijbridge.terminal

import com.intellij.execution.filters.ConsoleFilterProvider
import com.intellij.execution.filters.Filter
import com.intellij.openapi.project.Project

/** Classic-engine only: registers the pi file-path hyperlink filter. */
class PiConsoleFilterProvider : ConsoleFilterProvider {
    override fun getDefaultFilters(project: Project): Array<Filter> = arrayOf(PiFilePathFilter(project))
}