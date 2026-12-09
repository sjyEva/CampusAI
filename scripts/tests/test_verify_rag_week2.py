"""Harness tests only: the in-memory HTTP double is not backend acceptance evidence."""
import contextlib
import copy
import importlib.util
import io
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from urllib.parse import urlsplit

import requests


SCRIPT = Path(__file__).resolve().parents[1] / 'verify-rag-week2.py'
SPEC = importlib.util.spec_from_file_location('verify_rag_week2', SCRIPT)
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)
LESSON = 'Residual connections add the input to the transformed output.\nThey provide a direct path for gradient propagation.'
REPLACEMENT = 'Software testing executes programs to discover defects.\nTest cases specify inputs and expected results.'
PASSWORD = 'private-test-password-590'


class Response:
    def __init__(self, code=200, data=None, **fields):
        self.status_code = 200
        self.headers = {'Content-Type': 'application/json'}
        self.body = {'code': code, 'msg': 'ok', 'data': data, **fields}

    def json(self):
        return copy.deepcopy(self.body)


class BackendDouble:
    """Small stateful contract double for testing the verifier, not the application."""
    def __init__(self, conflict=None, loop_cursor=False, stale_replacement=False,
                 fail_upload_at=None, transport_error=False, refuse_delete=False,
                 wrong_response=None, duplicate_upload_at=None, source_override=None,
                 reuse_existing_id=None, teacher_list_response=None):
        self.materials = {}
        self.calls = []
        self.next_id = 1
        self.uploads = 0
        self.conflict = conflict
        self.loop_cursor = loop_cursor
        self.stale_replacement = stale_replacement
        self.fail_upload_at = fail_upload_at
        self.transport_error = transport_error
        self.refuse_delete = refuse_delete
        self.wrong_response = wrong_response
        self.duplicate_upload_at = duplicate_upload_at
        self.source_override = source_override or {}
        self.reuse_existing_id = reuse_existing_id
        self.teacher_list_response = teacher_list_response
        self.material_list_roles = []

    def close(self):
        pass

    def post(self, url, **kwargs):
        assert not kwargs['allow_redirects']
        return Response(token='token-for-'+kwargs['json']['username'])

    @staticmethod
    def public(material):
        return {key: copy.deepcopy(value) for key, value in material.items() if not key.startswith('_')}

    def source(self, material, ordinal):
        extension = material['filename'].rsplit('.', 1)[-1]
        return {'chunkId': f"{material['id']}-v{material['version']}-c{ordinal}",
                'materialId': material['id'], 'courseId': 1, 'version': material['version'],
                'filename': material['filename'], 'text': material['_texts'][ordinal-1],
                'pageNumber': 1 if extension == 'pdf' else None,
                'paragraphStart': ordinal if extension != 'pdf' else None, **self.source_override}

    @staticmethod
    def contents(filename, content):
        if filename.endswith('broken.pdf'):
            return []
        if filename.endswith('replacement.pdf') or filename.endswith('replacement.docx') or filename.endswith('replacement.txt'):
            return [REPLACEMENT]
        if filename.endswith('pagination.txt'):
            return content.decode('utf-8').splitlines()
        return [LESSON]

    def request(self, method, url, **kwargs):
        assert not kwargs['allow_redirects']
        path = urlsplit(url).path.split('/rag', 1)[1]
        params = kwargs.get('params', {})
        body = kwargs.get('json', {})
        self.calls.append((method, path, copy.deepcopy(params), copy.deepcopy(body)))
        other = kwargs['headers']['Authorization'].endswith('student2')
        teacher = kwargs['headers']['Authorization'].endswith('teacher')
        if path == '/search':
            query = params['q']
            if query == self.conflict:
                return Response(data={'status': 'ok', 'hits': [{'source': {'materialId': 'foreign-existing'}}]})
            hits = []
            for material in self.materials.values():
                if material['published']:
                    for ordinal, text in enumerate(material['_texts'], 1):
                        if query.lower() in text.lower():
                            hits.append({'source': self.source(material, ordinal), 'score': 1.0})
            return Response(data={'status': 'ok' if hits else 'no_evidence', 'hits': hits[:params.get('topK', 3)]})
        if path.startswith('/sources/'):
            chunk_id = path.rsplit('/', 1)[1]
            for material in self.materials.values():
                if material['published']:
                    for ordinal in range(1, material['chunkCount']+1):
                        source = self.source(material, ordinal)
                        if source['chunkId'] == chunk_id:
                            return Response(data=source)
            return Response(404)
        if path == '/materials' and method == 'GET':
            self.material_list_roles.append('teacher' if teacher else 'student')
            if teacher and self.teacher_list_response is not None:
                return self.teacher_list_response
            return Response(data=[self.public(item) for item in self.materials.values()
                                  if (teacher or item['published'])
                                  and ('chapterId' not in params or item['chapterId'] == params['chapterId'])])
        if path == '/materials' and method == 'POST':
            self.uploads += 1
            if self.uploads == self.fail_upload_at:
                return Response(500)
            if self.reuse_existing_id is not None:
                # A broken upload response aliases pre-existing data without creating anything.
                return Response(data=self.public(self.materials[self.reuse_existing_id]))
            if self.uploads == self.duplicate_upload_at:
                duplicate = self.public(next(iter(self.materials.values())))
                duplicate['version'] = 999
                return Response(data=duplicate)
            filename, stream, _ = kwargs['files']['file']
            content = stream.read() if hasattr(stream, 'read') else stream
            texts = self.contents(filename, content)
            material = {'id': 'own-'+str(self.next_id), 'filename': filename, 'version': 1,
                        'chapterId': int(kwargs['data']['chapterId']), 'published': False,
                        'parseStatus': 'READY' if texts else 'FAILED', 'chunkCount': len(texts),
                        'errorMessage': None if texts else 'broken fixture', '_texts': texts}
            self.next_id += 1
            self.materials[material['id']] = material
            return Response(data=self.public(material))

        parts = path.strip('/').split('/')
        material = self.materials.get(parts[1])
        if material is None or other:
            return Response(404)
        operation = parts[2] if len(parts) > 2 else ''
        version = body.get('expectedVersion', params.get('version'))
        if operation == 'preview':
            if self.transport_error:
                raise requests.ConnectionError('Echo '+PASSWORD+' Bearer token-for-student')
            if not material['published']:
                return Response(404)
            if version != material['version']:
                return Response(409)
            offset, limit = params['offset'], params['limit']
            end = min(offset+limit, material['chunkCount'])
            sources = [self.source(material, ordinal) for ordinal in range(offset+1, end+1)]
            cursor = end if end < material['chunkCount'] else None
            if self.loop_cursor and material['filename'].endswith('pagination.txt') and offset:
                cursor = offset
            return Response(data={'sources': sources, 'nextOffset': cursor})
        if version is not None and version != material['version']:
            return Response(409)
        if method == 'DELETE':
            if self.refuse_delete:
                return Response(409)
            del self.materials[material['id']]
            return Response()
        if operation == 'publication':
            if body['published'] and material['parseStatus'] != 'READY':
                return Response(409)
            material['published'] = body['published']
        elif operation == 'chapter':
            material['chapterId'] = body['chapterId']
        elif operation == 'reprocess':
            if material['parseStatus'] == 'FAILED':
                material['version'] += 1
        elif method == 'PUT':
            filename, stream, _ = kwargs['files']['file']
            texts = self.contents(filename, stream.read())
            if self.stale_replacement and 'replacement.' in filename:
                texts = [LESSON]
            material.update(filename=filename, version=material['version']+1, published=False,
                            parseStatus='READY' if texts else 'FAILED', chunkCount=len(texts),
                            errorMessage=None if texts else 'broken fixture', _texts=texts)
        else:
            raise AssertionError('Unexpected request '+method+' '+path)
        result = self.public(material)
        if ((self.wrong_response == 'replace' and method == 'PUT')
                or (self.wrong_response == 'reprocess' and operation == 'reprocess')
                or (self.wrong_response == 'reprocess_failed' and operation == 'reprocess' and material['parseStatus'] == 'FAILED')
                or self.wrong_response == operation):
            result['id'] = 'foreign-existing'
        return Response(data=result)


class VerifierTests(unittest.TestCase):
    @staticmethod
    def existing_material(material_id='foreign-existing', published=False):
        return {'id':material_id, 'filename':'existing.txt', 'version':7,
                'chapterId':102, 'published':published, 'parseStatus':'READY',
                'chunkCount':1, 'errorMessage':None, '_texts':['Unrelated original course material.']}

    def run_verifier(self, backend, keep=False):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)/'result.json'
            args = ['--output', str(output), '--revision', 'test-revision-77', '--operator', 'E-test',
                    '--environment', 'in-memory-http-double'] + (['--keep'] if keep else [])
            with patch.object(VERIFY.requests, 'Session', return_value=backend), \
                    patch.dict(os.environ, {'CAMPUSAI_DEV_PASSWORD': PASSWORD,
                                           'CAMPUSAI_TEACHER_PASSWORD': PASSWORD,
                                           'CAMPUSAI_STUDENT_PASSWORD': PASSWORD,
                                           'CAMPUSAI_STUDENT2_PASSWORD': PASSWORD}), \
                    contextlib.redirect_stdout(io.StringIO()) as stdout:
                exit_code = VERIFY.main(args)
            report_text = output.read_text(encoding='utf-8')
            return exit_code, json.loads(report_text), report_text+stdout.getvalue()

    def test_complete_flow_checks_new_behaviors_and_cleans_own_materials(self):
        backend = BackendDouble()
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 0, report.get('error'))
        self.assertEqual(backend.materials, {})
        self.assertEqual(report['remainingCreatedIds'], [])
        self.assertEqual(report['revision'], 'test-revision-77')
        self.assertEqual(report['operator'], 'E-test')
        self.assertEqual(report['environment'], 'in-memory-http-double')
        self.assertEqual(report['modelRequests'], 0)
        assignments = [call[3]['chapterId'] for call in backend.calls if call[1].endswith('/chapter')]
        self.assertEqual(assignments, [None, 102]*3)
        offsets = [call[2]['offset'] for call in backend.calls
                   if call[1].endswith('/preview') and call[2]['limit'] == 2]
        self.assertEqual(offsets, [0, 2, 4, 6])
        labels = [check['check'] for check in report['checks']]
        self.assertEqual(labels.count('replacement search returns current new text'), 3)
        self.assertIn('pagination preserves complete ordered text', labels)

    def test_keep_rerun_stops_before_mutating_existing_fixtures(self):
        backend = BackendDouble()
        code, report, _ = self.run_verifier(backend, keep=True)
        self.assertEqual(code, 0, report.get('error'))
        self.assertEqual(len(report['keptMaterials']), 3)
        before = copy.deepcopy(backend.materials)
        backend.calls.clear()
        code, report, _ = self.run_verifier(backend, keep=True)
        self.assertEqual(code, 1)
        self.assertEqual(report['error']['type'], 'environment_precondition')
        self.assertEqual(backend.materials, before)
        self.assertTrue(all(call[0] == 'GET' for call in backend.calls))
        self.assertEqual(report['remainingCreatedIds'], [])

    def test_each_conflicting_query_fails_preflight_without_writes(self):
        for query in ('residual connections', 'qubit entanglement', 'software testing'):
            with self.subTest(query=query):
                backend = BackendDouble(conflict=query)
                code, report, _ = self.run_verifier(backend)
                self.assertEqual(code, 1)
                self.assertEqual(report['error']['type'], 'environment_precondition')
                self.assertEqual(backend.uploads, 0)
                self.assertTrue(all(call[0] == 'GET' for call in backend.calls))

    def test_nonadvancing_cursor_fails_and_cleans_pagination_fixture(self):
        backend = BackendDouble(loop_cursor=True)
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertEqual(report['error']['message'], 'pagination cursor advances')
        self.assertEqual(backend.materials, {})

    def test_stale_replacement_text_fails_and_cleanup_uses_current_version(self):
        backend = BackendDouble(stale_replacement=True)
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertEqual(report['error']['message'], 'replacement search returns current new text')
        self.assertEqual(backend.materials, {})
        deletes = [call for call in backend.calls if call[0] == 'DELETE']
        self.assertEqual(deletes[-1][2]['version'], 2)

    def test_partial_keep_failure_removes_this_runs_kept_fixture(self):
        backend = BackendDouble(fail_upload_at=7)
        code, report, _ = self.run_verifier(backend, keep=True)
        self.assertEqual(code, 1)
        self.assertEqual(backend.materials, {})
        self.assertEqual(report['keptMaterials'], [])
        self.assertEqual(report['remainingCreatedIds'], [])

    def test_transport_error_cannot_persist_password_or_token(self):
        backend = BackendDouble(transport_error=True)
        code, report, output = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertEqual(report['error']['type'], 'ConnectionError')
        self.assertNotIn(PASSWORD, output)
        self.assertNotIn('token-for-student', output)
        self.assertIn('[REDACTED]', output)
        self.assertEqual(backend.materials, {})

    def test_cleanup_conflict_is_reported_without_unversioned_retry(self):
        backend = BackendDouble(refuse_delete=True)
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertEqual(len(report['cleanupErrors']), 1)
        self.assertEqual(report['remainingCreatedIds'], ['own-1'])
        deletes = [call for call in backend.calls if call[0] == 'DELETE']
        self.assertTrue(all(call[2].get('version') == 2 for call in deletes))
        self.assertEqual({call[1] for call in deletes}, {'/materials/own-1'})

    def test_page_collector_follows_gapped_server_cursor(self):
        material = {'id': 'fixture', 'version': 3, 'chunkCount': 3}
        calls = []
        def fetch(offset, limit):
            calls.append(offset)
            ordinal, cursor = {0: (2, 2), 2: (5, 5), 5: (9, None)}[offset]
            return {'sources': [{'materialId': 'fixture', 'version': 3, 'chunkId': str(ordinal)}], 'nextOffset': cursor}
        def verify(label, condition, actual, expected):
            self.assertTrue(condition, label)
        sources, pages = VERIFY.collect_preview_pages(fetch, material, verify, limit=1)
        self.assertEqual(calls, [0, 2, 5])
        self.assertEqual([source['chunkId'] for source in sources], ['2', '5', '9'])
        self.assertEqual(pages, 3)

    def test_page_collector_detects_truncated_last_page(self):
        material = {'id': 'fixture', 'version': 1, 'chunkCount': 2}
        def verify(label, condition, actual, expected):
            if not condition:
                raise AssertionError(label)
        with self.assertRaisesRegex(AssertionError, 'visits every stored chunk'):
            VERIFY.collect_preview_pages(lambda offset, limit: {
                'sources': [{'materialId': 'fixture', 'version': 1, 'chunkId': 'one'}], 'nextOffset': None},
                material, verify)

    def test_base_url_rejects_embedded_credentials_without_echoing_them(self):
        with patch.object(VERIFY.requests, 'Session') as session, contextlib.redirect_stderr(io.StringIO()) as stderr:
            with self.assertRaises(SystemExit):
                VERIFY.main(['--output', 'unused.json', '--base-url', 'http://teacher:'+PASSWORD+'@localhost:8080'])
        session.assert_not_called()
        self.assertNotIn(PASSWORD, stderr.getvalue())

    def test_existing_report_is_preserved_before_any_http_session(self):
        with tempfile.TemporaryDirectory() as directory:
            output = Path(directory)/'existing.json'
            original = b'{"original": "first acceptance result"}\n'
            output.write_bytes(original)
            with patch.object(VERIFY.requests, 'Session') as session, contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as error:
                    VERIFY.main(['--output', str(output)])
            self.assertEqual(error.exception.code, 2)
            session.assert_not_called()
            self.assertEqual(output.read_bytes(), original)

    def test_wrong_response_ids_never_widen_cleanup_ownership(self):
        for operation in ('replace', 'reprocess', 'reprocess_failed', 'publication', 'chapter'):
            with self.subTest(operation=operation):
                backend = BackendDouble(wrong_response=operation)
                foreign = {'id':'foreign-existing', 'filename':'foreign.txt', 'version':1,
                           'chapterId':999, 'published':False, 'parseStatus':'READY',
                           'chunkCount':1, 'errorMessage':None, '_texts':['Unrelated private material.']}
                backend.materials[foreign['id']] = copy.deepcopy(foreign)
                code, report, _ = self.run_verifier(backend)
                self.assertEqual(code, 1)
                self.assertEqual(report['error']['type'], 'AssertionError')
                self.assertEqual(backend.materials['foreign-existing'], foreign)
                self.assertNotIn('foreign-existing', report['remainingCreatedIds'])
                mutations = [call for call in backend.calls if call[0] in ('POST','PUT','PATCH','DELETE')]
                self.assertTrue(all('foreign-existing' not in call[1] for call in mutations))
                self.assertTrue(all(item['materialId'] != 'foreign-existing' for item in report.get('cleanupErrors', [])))

    def test_duplicate_upload_id_does_not_overwrite_owned_cleanup_version(self):
        backend = BackendDouble(duplicate_upload_at=7)
        code, report, _ = self.run_verifier(backend, keep=True)
        self.assertEqual(code, 1)
        self.assertEqual(report['error']['message'], 'upload returns a new material identity')
        self.assertEqual(backend.materials, {})
        self.assertEqual(report['remainingCreatedIds'], [])
        self.assertTrue(all(call[2]['version'] != 999 for call in backend.calls if call[0] == 'DELETE'))

    def test_consistent_wrong_course_or_version_in_search_and_source_is_rejected(self):
        for override in ({'courseId':2}, {'version':99}):
            with self.subTest(override=override):
                backend = BackendDouble(source_override=override)
                code, report, _ = self.run_verifier(backend)
                self.assertEqual(code, 1)
                self.assertEqual(report['error']['message'], 'lesson search has current course/version/text')
                self.assertEqual(backend.materials, {})

    def assert_existing_id_reuse_is_rejected(self, published):
        foreign = self.existing_material(published=published)
        backend = BackendDouble(reuse_existing_id=foreign['id'])
        backend.materials[foreign['id']] = copy.deepcopy(foreign)
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertEqual(backend.materials, {foreign['id']:foreign},
                         'Aliased upload response must not modify or delete the existing material')
        self.assertEqual(backend.uploads, 1)
        self.assertEqual(report['remainingCreatedIds'], [])
        self.assertEqual(report['keptMaterials'], [])
        mutations = [call for call in backend.calls if call[0] in ('POST','PUT','PATCH','DELETE')]
        self.assertEqual([(call[0], call[1]) for call in mutations], [('POST','/materials')])
        self.assertEqual(backend.material_list_roles[0], 'teacher')
        first_listing = next(index for index, call in enumerate(backend.calls)
                             if call[0] == 'GET' and call[1] == '/materials')
        first_upload = next(index for index, call in enumerate(backend.calls) if call[0] == 'POST')
        self.assertLess(first_listing, first_upload)

    def test_upload_response_reusing_existing_draft_id_cannot_mutate_or_delete_it(self):
        self.assert_existing_id_reuse_is_rejected(published=False)

    def test_upload_response_reusing_unrelated_published_id_cannot_delete_it(self):
        self.assert_existing_id_reuse_is_rejected(published=True)

    def test_teacher_listing_error_fails_before_any_write(self):
        foreign = self.existing_material()
        backend = BackendDouble(teacher_list_response=Response(500))
        backend.materials[foreign['id']] = copy.deepcopy(foreign)
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 1)
        self.assertFalse(report['success'])
        self.assertEqual(backend.uploads, 0)
        self.assertTrue(all(call[0] == 'GET' for call in backend.calls))
        self.assertEqual(backend.materials, {foreign['id']:foreign})
        self.assertEqual(report['remainingCreatedIds'], [])

    def test_incomplete_teacher_listing_fails_closed_before_any_write(self):
        incomplete = (None, {'items':[]}, [{}], [{'id':None}], [{'id':''}],
                      [{'id':'   '}], [{'id':123}], [{'id':'valid-existing'}, {}])
        for data in incomplete:
            with self.subTest(data=data):
                backend = BackendDouble(teacher_list_response=Response(data=data))
                code, report, _ = self.run_verifier(backend)
                self.assertEqual(code, 1)
                self.assertFalse(report['success'])
                self.assertEqual(backend.uploads, 0)
                self.assertTrue(all(call[0] == 'GET' for call in backend.calls))
                self.assertEqual(report['remainingCreatedIds'], [])

    def test_existing_unrelated_materials_remain_untouched_during_successful_run(self):
        backend = BackendDouble()
        before = {material['id']:material for material in (
            self.existing_material('existing-draft'), self.existing_material('existing-published', published=True))}
        backend.materials.update(copy.deepcopy(before))
        code, report, _ = self.run_verifier(backend)
        self.assertEqual(code, 0, report.get('error'))
        self.assertEqual(backend.materials, before)
        self.assertEqual(backend.material_list_roles[0], 'teacher')
        self.assertEqual(report['remainingCreatedIds'], [])


if __name__ == '__main__':
    unittest.main()
