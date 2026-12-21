package com.torve.data.addon

data class SourceFilterOption(val key: String, val label: String)

expect object SourceFilters {
    fun options(streams: List<ParsedStream>): List<SourceFilterOption>
    fun matches(stream: ParsedStream, filter: String): Boolean
    fun providerLabel(stream: ParsedStream): String
}
