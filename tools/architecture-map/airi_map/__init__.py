"""airi-map: local-first architecture mapping and dependency intelligence.

The package is split into a project-agnostic *core* (discovery, extraction,
normalisation, validation, indexing, reports, queries) and an *adapter*
(`airi_adapter`) that holds every AIRI-specific rule.  The core never imports
the adapter.
"""
TOOL_NAME = "airi-map"
TOOL_VERSION = "1.0.1"
# Bump when extraction logic changes: invalidates every per-file cache entry.
EXTRACTOR_VERSION = "1.1.0"
