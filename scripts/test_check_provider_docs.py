#!/usr/bin/env python3
"""Offline tests for transient failures in the provider-docs monitor."""
from __future__ import annotations

import hashlib
import unittest
import urllib.error
from unittest.mock import MagicMock, patch

try:
    from . import check_provider_docs
except ImportError:
    import check_provider_docs


class ProviderDocsFetchRetryTests(unittest.TestCase):
    def _response(self, body: bytes = b"official docs") -> MagicMock:
        response = MagicMock()
        response.__enter__.return_value = response
        response.status = 200
        response.headers.get_content_type.return_value = "text/markdown"
        response.read.return_value = body
        return response

    @patch.object(check_provider_docs.time, "sleep")
    @patch.object(check_provider_docs.urllib.request, "urlopen")
    def test_retries_transient_network_error_and_returns_verified_content(self, urlopen, sleep):
        body = b"official docs"
        urlopen.side_effect = [urllib.error.URLError("temporary network failure"), self._response(body)]

        digest, status, content_type = check_provider_docs.fetch("https://docs.example.test/reference.md")

        self.assertEqual(hashlib.sha256(check_provider_docs.normalize(body)).hexdigest(), digest)
        self.assertEqual(200, status)
        self.assertEqual("text/markdown", content_type)
        self.assertEqual(2, urlopen.call_count)
        sleep.assert_called_once_with(1)

    @patch.object(check_provider_docs.time, "sleep")
    @patch.object(check_provider_docs.urllib.request, "urlopen")
    def test_retries_transient_http_status_with_bounded_backoff(self, urlopen, sleep):
        temporary = urllib.error.HTTPError("https://docs.example.test/reference.md", 503, "Unavailable", None, None)
        urlopen.side_effect = [temporary, self._response()]

        result = check_provider_docs.fetch("https://docs.example.test/reference.md")

        self.assertEqual(200, result[1])
        self.assertEqual(2, urlopen.call_count)
        sleep.assert_called_once_with(1)

    @patch.object(check_provider_docs.time, "sleep")
    @patch.object(check_provider_docs.urllib.request, "urlopen")
    def test_does_not_retry_permanent_http_error(self, urlopen, sleep):
        permanent = urllib.error.HTTPError("https://docs.example.test/reference.md", 404, "Not Found", None, None)
        urlopen.side_effect = permanent

        with self.assertRaises(urllib.error.HTTPError):
            check_provider_docs.fetch("https://docs.example.test/reference.md")

        urlopen.assert_called_once()
        sleep.assert_not_called()

    @patch.object(check_provider_docs.time, "sleep")
    @patch.object(check_provider_docs.urllib.request, "urlopen")
    def test_stops_after_configured_attempts_and_preserves_failure(self, urlopen, sleep):
        failure = urllib.error.URLError("still offline")
        urlopen.side_effect = [failure, failure, failure]

        with self.assertRaises(urllib.error.URLError):
            check_provider_docs.fetch("https://docs.example.test/reference.md")

        self.assertEqual(check_provider_docs.FETCH_ATTEMPTS, urlopen.call_count)
        self.assertEqual([1, 2], [call.args[0] for call in sleep.call_args_list])


if __name__ == "__main__":
    unittest.main(verbosity=2)
