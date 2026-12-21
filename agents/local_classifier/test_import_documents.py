import base64
import hashlib
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

from import_documents import CHUNK_BYTES, import_file


class ImportTests(unittest.IsolatedAsyncioTestCase):
    async def test_binary_chunks_are_exact_and_manifest_resumes_after_lost_final_response(self):
        data = bytes(range(256)) * (CHUNK_BYTES // 256 + 1)
        received, calls = bytearray(), []
        fail_final = True

        class FakeClient:
            async def call_tool(self, name, args):
                nonlocal fail_final
                self.last_args = args
                calls.append(args)
                chunk = base64.b64decode(args['content_base64'])
                self.assertion = name == 'upload_document' and args['sha256'] == hashlib.sha256(data).hexdigest()
                if args['offset'] == len(received):
                    received.extend(chunk)
                else:
                    assert bytes(received[args['offset']:args['offset'] + len(chunk)]) == chunk
                if len(received) == len(data):
                    if fail_final:
                        fail_final = False
                        raise OSError('Simulated lost final response')
                    result = {'document_id': 'saved-document', 'status': 'pending', 'next_offset': len(data),
                              'original_sha256': args['sha256']}
                else:
                    result = {'status': 'uploading', 'next_offset': len(received)}
                return SimpleNamespace(is_error=False, structured_content=result)

        client = FakeClient()
        manifest = {'files': {}}
        snapshots = []
        with tempfile.TemporaryDirectory() as folder:
            source = Path(folder) / 'binary.pdf'
            source.write_bytes(data)
            with self.assertRaises(OSError):
                await import_file(client, source, manifest, lambda: snapshots.append(True))
            previous_id = next(iter(manifest['files'].values()))['upload_id']
            result = await import_file(client, source, manifest, lambda: snapshots.append(True))
            self.assertEqual(bytes(received), data)
            self.assertEqual(result['document_id'], 'saved-document')
            self.assertEqual(result['upload_id'], previous_id)
            self.assertEqual(calls[-1], calls[-2])
            self.assertTrue(client.assertion)
            before = len(calls)
            await import_file(client, source, manifest, lambda: None)
            self.assertEqual(len(calls), before)
