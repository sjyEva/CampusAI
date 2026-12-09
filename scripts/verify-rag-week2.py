"""Real HTTP regression for E's week-two interfaces. Does not call a model.

Requires requests. Use a dedicated test course whose published corpus has no
matches for the fixture queries. The preflight performs no writes; a course left
with --keep fixtures needs a fresh test course for another run. Credentials stay
in memory. This script never deletes fixtures created by a previous run.
"""
import argparse
import datetime as dt
import hashlib
import json
import os
from pathlib import Path
import platform
import sys
from urllib.parse import urlsplit
import uuid

import requests


class EnvironmentPreconditionError(RuntimeError):
    pass


def pagination_fixture():
    """Additional self-authored fixture; the frozen week-two cases stay unchanged."""
    paragraphs = [
        f"Pagination section {number:02d}. "
        + "Readers follow the returned cursor to inspect every paragraph in order. " * 7
        + f"End of section {number:02d}."
        for number in range(1, 8)
    ]
    return ('\n'.join(paragraphs) + '\n').encode('utf-8')


def collect_preview_pages(fetch_page, material, verify, limit=2):
    """Follow the server cursor, reject loops/duplicates, and account for all chunks."""
    offset = 0
    sources = []
    seen = set()
    pages = 0
    while True:
        page = fetch_page(offset, limit)
        rows = page['sources']
        pages += 1
        verify('pagination page has bounded nonempty sources',
               isinstance(rows, list) and 0 < len(rows) <= limit,
               {'offset': offset, 'count': len(rows)}, {'min': 1, 'max': limit})
        for source in rows:
            verify('pagination source identity/version is current',
                   source['materialId'] == material['id'] and source['version'] == material['version']
                   and source['chunkId'] not in seen,
                   {'materialId': source['materialId'], 'version': source['version'], 'chunkId': source['chunkId']},
                   {'materialId': material['id'], 'version': material['version'], 'uniqueChunk': True})
            seen.add(source['chunkId'])
            sources.append(source)
        verify('pagination does not exceed stored chunk count', len(sources) <= material['chunkCount'],
               len(sources), material['chunkCount'])
        cursor = page['nextOffset']
        if cursor is None:
            break
        verify('pagination cursor advances', type(cursor) is int and cursor > offset,
               {'previous': offset, 'next': cursor}, 'strictly increasing integer cursor')
        verify('pagination continuation leaves unread chunks', len(sources) < material['chunkCount'],
               len(sources), 'fewer than stored chunk count before continuation')
        offset = cursor
    verify('pagination visits every stored chunk', len(sources) == material['chunkCount'],
           len(sources), material['chunkCount'])
    return sources, pages


def redact_report(value, secrets):
    """Server errors can echo input; never persist a captured password or token."""
    if isinstance(value, str):
        for secret in sorted({secret for secret in secrets if secret}, key=len, reverse=True):
            value = value.replace(secret, '[REDACTED]')
        return value
    if isinstance(value, list):
        return [redact_report(item, secrets) for item in value]
    if isinstance(value, dict):
        return {key: redact_report(item, secrets) for key, item in value.items()}
    return value


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://127.0.0.1:8080')
    parser.add_argument('--course', type=int, default=1)
    parser.add_argument('--chapter', type=int, default=102)
    parser.add_argument('--teacher', default='teacher')
    parser.add_argument('--student', default='student')
    parser.add_argument('--other-student', default='student2')
    parser.add_argument('--output', type=Path, required=True, help='New report path; existing files are never overwritten')
    parser.add_argument('--keep', action='store_true', help='Keep three fresh published fixtures after a successful run')
    parser.add_argument('--revision', default='not-recorded', help='Exact backend Git commit under test')
    parser.add_argument('--operator', default='not-recorded', help='Operator name or team identifier; no credentials')
    parser.add_argument('--environment', default='not-recorded', help='Environment/database label; no connection secrets')
    args = parser.parse_args(argv)
    target = urlsplit(args.base_url)
    if (target.scheme not in ('http', 'https') or not target.hostname or target.username is not None
            or target.password is not None or target.query or target.fragment):
        parser.error('--base-url must be an HTTP(S) address without credentials, query or fragment')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    try:
        output_handle = args.output.open('x', encoding='utf-8')
    except FileExistsError:
        parser.error('--output already exists; choose a new report path before running any HTTP requests')
    # Own the report path before opening a session, and close it even if setup or reporting fails.
    with output_handle:
        return run(args, output_handle)


def run(args, output_handle):
    root = Path(__file__).resolve().parents[1]
    fixtures = root / 'docs/rag/week2/samples'
    cases = json.loads((fixtures.parent / 'cases.json').read_text(encoding='utf-8'))
    for name, digest in cases['files'].items():
        if hashlib.sha256((fixtures/name).read_bytes()).hexdigest() != digest:
            raise RuntimeError('Fixture hash changed: '+name)
    base = args.base_url.rstrip('/')
    prefix = f'/campusai/courses/{args.course}/rag'
    session = requests.Session()
    tokens = {}
    secrets = []
    created = {}
    uploaded_ids = set()
    existing_ids = set()
    kept = []
    report = {'startedUtc': dt.datetime.now(dt.timezone.utc).isoformat(), 'baseUrl': base,
              'courseId': args.course, 'chapterId': args.chapter, 'cases': cases,
              'revision': args.revision, 'operator': args.operator, 'environment': args.environment,
              'runtime': {'python': platform.python_version(), 'platform': platform.system()},
              'checks': [], 'keptMaterials': kept, 'modelRequests': 0, 'success': False}
    marker = 'week2-' + uuid.uuid4().hex[:10]

    def verify(label, condition, actual, expected):
        report['checks'].append({'check': label, 'passed': bool(condition), 'expected': expected, 'actual': actual})
        if not condition:
            raise AssertionError(label)

    def call(label, method, path, who='teacher', expected=200, **kwargs):
        response = session.request(method, base+path, headers={'Authorization': tokens[who]},
                                   timeout=45, allow_redirects=False, **kwargs)
        try:
            result = response.json()
        except ValueError:
            verify(label, False, {'http': response.status_code, 'contentType': response.headers.get('Content-Type')}, {'code':expected})
        actual = {'http': response.status_code, 'code': result.get('code'), 'message': result.get('msg')}
        verify(label, response.status_code in (200, expected) and result.get('code') == expected, actual, {'code':expected})
        return result.get('data')

    def register_upload(result):
        material_id = result['id']
        verify('upload returns a new material identity', isinstance(material_id, str) and bool(material_id)
               and material_id not in existing_ids and material_id not in uploaded_ids, material_id,
               'an ID absent from the initial teacher list and all earlier uploads in this run')
        uploaded_ids.add(material_id)
        created[material_id] = result['version']
        return result

    def require_owned(material):
        material_id = material['id']
        if material_id in existing_ids or material_id not in created:
            raise AssertionError('Refusing to mutate a material not created by this run')
        return material_id

    def require_response_id(result, material_id):
        verify('mutation response keeps requested material identity', result.get('id') == material_id,
               result.get('id'), material_id)

    def source_matches(source, material, text):
        return (source.get('materialId') == material['id'] and source.get('courseId') == args.course
                and source.get('version') == material['version'] and text in source.get('text', ''))

    def upload(name, chapter=True):
        data = {'chapterId':str(args.chapter)} if chapter else {}
        with (fixtures/name).open('rb') as handle:
            result = call('upload '+name,'POST',prefix+'/materials',data=data,
                          files={'file':(marker+'-'+name,handle,'application/octet-stream')})
        return register_upload(result)

    def upload_generated(name, content):
        result = call('upload '+name, 'POST', prefix+'/materials', data={'chapterId': str(args.chapter)},
                      files={'file': (marker+'-'+name, content, 'text/plain')})
        return register_upload(result)

    def publish(material, enabled=True, version=None, expected=200):
        material_id = require_owned(material)
        result = call('publish' if enabled else 'unpublish','PATCH',prefix+f"/materials/{material_id}/publication",
                      expected=expected,json={'published':enabled,'expectedVersion':version or material['version']})
        if expected == 200:
            require_response_id(result, material_id)
        return result

    def replace(material, name):
        material_id = require_owned(material)
        with (fixtures/name).open('rb') as handle:
            result = call('replace '+name,'PUT',prefix+f"/materials/{material_id}",
                          params={'version':material['version']},files={'file':(marker+'-'+name,handle,'application/octet-stream')})
        require_response_id(result, material_id)
        created[material_id] = result['version']
        return result

    def reprocess(material, label):
        material_id = require_owned(material)
        result = call(label, 'POST', prefix+f"/materials/{material_id}/reprocess",
                      params={'version': material['version']})
        require_response_id(result, material_id)
        created[material_id] = result['version']
        return result

    def preview(material, who='student', expected=200, version=None, offset=0, limit=1):
        return call('preview','GET',prefix+f"/materials/{material['id']}/preview",who,expected,
                    params={'version':material['version'] if version is None else version,'offset':offset,'limit':limit})

    def assign_chapter(material, chapter_id, source):
        material_id = require_owned(material)
        changed = call('clear chapter' if chapter_id is None else 'rebind chapter', 'PATCH',
                       prefix+f"/materials/{material_id}/chapter",
                       json={'chapterId': chapter_id, 'expectedVersion': material['version']})
        verify('chapter change preserves content identity/version/publication',
               changed['id'] == material['id'] and changed['version'] == material['version']
               and changed['chunkCount'] == material['chunkCount'] and changed['published']
               and changed['chapterId'] == chapter_id,
               changed, {'id': material['id'], 'version': material['version'],
                         'chunkCount': material['chunkCount'], 'published': True, 'chapterId': chapter_id})
        original = call('source after chapter change', 'GET', prefix+'/sources/'+source['chunkId'], 'student')
        verify('chapter change preserves existing source', original == source, original, source)
        listed = call('chapter list after assignment', 'GET', prefix+'/materials', 'student',
                      params={'chapterId': args.chapter})
        verify('chapter membership follows assignment',
               any(item['id'] == material['id'] for item in listed) == (chapter_id is not None),
               [item['id'] for item in listed], {'included': chapter_id is not None})

    def erase(material):
        material_id = require_owned(material)
        call('delete own fixture','DELETE',prefix+f"/materials/{material_id}",params={'version':material['version']})
        created.pop(material_id)

    try:
        for role, username, envname in [('teacher',args.teacher,'CAMPUSAI_TEACHER_PASSWORD'),
                                        ('student',args.student,'CAMPUSAI_STUDENT_PASSWORD'),
                                        ('other',args.other_student,'CAMPUSAI_STUDENT2_PASSWORD')]:
            password = os.environ.get(envname) or os.environ.get('CAMPUSAI_DEV_PASSWORD','CampusAI-Dev-2026')
            secrets.append(password)
            response = session.post(base+'/login',json={'username':username,'password':password},timeout=25,
                                    allow_redirects=False)
            result = response.json()
            verify('login '+role,response.status_code==200 and result.get('code')==200 and bool(result.get('token')),
                   {'http':response.status_code,'code':result.get('code')},'authenticated')
            tokens[role] = 'Bearer '+result['token']
            secrets.extend((result['token'], tokens[role]))

        # Search cannot see drafts or unrelated documents. Snapshot the unfiltered
        # teacher list before uploads so an aliased upload response never grants
        # ownership of a pre-existing material to this verifier.
        existing = call('snapshot existing teacher materials', 'GET', prefix+'/materials', 'teacher')
        verify('teacher material list contains valid identities',
               isinstance(existing, list) and all(isinstance(item, dict)
                   and isinstance(item.get('id'), str) and bool(item['id'].strip()) for item in existing),
               {'responseType':type(existing).__name__}, 'a complete list of material objects with nonempty string IDs')
        existing_ids.update(item['id'] for item in existing)
        report['preExistingMaterialIds'] = sorted(existing_ids)

        # Detect retained fixtures and conflicting corpus content before any mutation.
        # Matching a newly uploaded UUID inside Top 10 is meaningful only in this isolated setup.
        for name in ('hitQuestion', 'noEvidenceQuestion', 'replacementQuestion'):
            result = call('preflight '+name, 'GET', prefix+'/search', 'student',
                          params={'q': cases[name], 'topK': 10})
            empty = result['status'] == 'no_evidence' and result['hits'] == []
            report['checks'].append({'check': 'isolated course '+name, 'passed': empty,
                                     'expected': 'no_evidence with no hits before uploads',
                                     'actual': {'status': result['status'], 'hitCount': len(result['hits'])}})
            if not empty:
                raise EnvironmentPreconditionError(
                    'The course already returns evidence for '+name+'. Use a fresh dedicated test course; '
                    'this run has uploaded nothing and will not remove existing materials.')

        lesson_text=(fixtures/'lesson.txt').read_text(encoding='utf-8').splitlines()[0]
        for extension in ('pdf','docx','txt'):
            material = upload('lesson.'+extension)
            verify('parsed '+extension,material['parseStatus']=='READY' and not material['published'] and material['chapterId']==args.chapter,
                   material,{'parseStatus':'READY','published':False,'chapterId':args.chapter})
            preview(material,expected=404)
            publish(material)
            listed=call('chapter list','GET',prefix+'/materials','student',params={'chapterId':args.chapter})
            verify('same UUID in chapter list',any(x['id']==material['id'] for x in listed),[x['id'] for x in listed],material['id'])
            found=call('known question','GET',prefix+'/search','student',params={'q':cases['hitQuestion'],'topK':10})
            matches=[x['source'] for x in found['hits'] if x['source']['materialId']==material['id']]
            verify('search hits uploaded '+extension,bool(matches),[x['materialId'] for x in matches],material['id'])
            verify('lesson search has current course/version/text',
                   all(source_matches(item, material, lesson_text) for item in matches), matches,
                   {'courseId':args.course,'version':material['version'],'contains':lesson_text})
            source=matches[0]
            expected_location=cases['expectedLocations'][extension]
            verify('real location '+extension,all(source.get(k)==v for k,v in expected_location.items()),
                   {k:source.get(k) for k in expected_location},expected_location)
            original=call('source','GET',prefix+'/sources/'+source['chunkId'],'student')
            verify('source identical',original==source,original,source)
            assign_chapter(material, None, source)
            assign_chapter(material, args.chapter, source)
            page=preview(material)
            verify('lesson preview has current course/version/text', bool(page['sources'])
                   and all(source_matches(item, material, lesson_text) for item in page['sources']), page,
                   {'materialId':material['id'],'courseId':args.course,'version':material['version'],'contains':lesson_text})
            preview(material,who='other',expected=404)
            call('cross-course file','GET',prefix+f"/materials/{material['id']}/file",'other',404)
            negative=call('uncovered question','GET',prefix+'/search','student',params={'q':cases['noEvidenceQuestion']})
            verify('uncovered has no evidence',negative['status']=='no_evidence' and not negative['hits'],negative,'no_evidence with no hits')
            repeat=reprocess(material,'repeat processing')
            verify('repeat preserves version/chunks',repeat['version']==material['version'] and repeat['chunkCount']==material['chunkCount']
                   and repeat['published'],repeat,{'version':material['version'],'chunkCount':material['chunkCount'],'published':True})
            publish(material,False)
            preview(material,expected=404)
            call('old source after unpublish','GET',prefix+'/sources/'+source['chunkId'],'student',404)
            absent=call('search after unpublish','GET',prefix+'/search','student',params={'q':cases['hitQuestion'],'topK':10})
            verify('unpublished absent from search',all(x['source']['materialId']!=material['id'] for x in absent['hits']),absent,'uploaded UUID absent')
            updated=replace(material,'replacement.'+extension)
            verify('replacement keeps chapter and increments version',updated['chapterId']==args.chapter and updated['version']==material['version']+1
                   and not updated['published'],updated,{'version':material['version']+1,'chapterId':args.chapter,'published':False})
            publish(updated,version=material['version'],expected=409)
            publish(updated)
            preview(updated,version=material['version'],expected=409)
            call('old source after replacement','GET',prefix+'/sources/'+source['chunkId'],'student',404)
            call('old file version','GET',prefix+f"/materials/{updated['id']}/file",'student',409,params={'version':material['version']})
            newpage=preview(updated)
            newsource=newpage['sources'][0]['chunkId']
            replacement=call('replacement question','GET',prefix+'/search','student',
                             params={'q':cases['replacementQuestion'],'topK':10})
            replacements=[hit['source'] for hit in replacement['hits'] if hit['source']['materialId']==updated['id']]
            replacement_text=(fixtures/'replacement.txt').read_text(encoding='utf-8').splitlines()[0]
            verify('replacement search returns current new text',
                   replacement['status']=='ok' and bool(replacements)
                   and all(source_matches(item,updated,replacement_text) for item in replacements),
                   replacements, {'courseId':args.course,'version':updated['version'],'contains':replacement_text})
            verify('replacement preview contains new text',
                   source_matches(newpage['sources'][0],updated,replacement_text), newpage['sources'][0],
                   {'courseId':args.course,'version':updated['version'],'contains':replacement_text})
            erase(updated)
            preview(updated,expected=404)
            call('source after deletion','GET',prefix+'/sources/'+newsource,'student',404)

        long_text=pagination_fixture()
        report['generatedFixture']={'name':'pagination.txt', 'provenance':'Self-authored additional pagination fixture',
                                    'sha256':hashlib.sha256(long_text).hexdigest(), 'bytes':len(long_text),
                                    'paragraphs':len(long_text.decode('utf-8').splitlines())}
        paged=upload_generated('pagination.txt',long_text)
        verify('pagination fixture has multiple pages', paged['parseStatus']=='READY' and paged['chunkCount']>4,
               {'parseStatus':paged['parseStatus'],'chunkCount':paged['chunkCount']}, 'READY with more than four chunks')
        publish(paged)
        all_sources,page_count=collect_preview_pages(
            lambda offset,limit:preview(paged,offset=offset,limit=limit),paged,verify)
        verify('pagination follows at least three pages',page_count>=3,page_count,'at least three pages')
        verify('pagination sources belong to the tested course',
               all(source['courseId']==args.course for source in all_sources),
               [source['courseId'] for source in all_sources],args.course)
        verify('pagination preserves complete ordered text',
               '\n'.join(source['text'] for source in all_sources)==long_text.decode('utf-8').strip(),
               [source['chunkId'] for source in all_sources], 'complete generated text in original order')
        erase(paged)

        broken=upload('broken.pdf')
        verify('parse failure retains no chunks',broken['parseStatus']=='FAILED' and broken['chunkCount']==0 and bool(broken['errorMessage']),
               broken,{'parseStatus':'FAILED','chunkCount':0,'errorMessage':'nonempty'})
        publish(broken,expected=409)
        retried=reprocess(broken,'retry broken file')
        verify('failed retry has no usable fragments',retried['parseStatus']=='FAILED' and retried['chunkCount']==0,retried,'FAILED / 0 chunks')
        repaired=replace(retried,'lesson.txt')
        verify('valid replacement repairs failure',repaired['parseStatus']=='READY' and not repaired['published'],repaired,'READY draft')
        publish(repaired);preview(repaired);erase(repaired)
        if args.keep:
            for extension in ('pdf','docx','txt'):
                item=upload('lesson.'+extension);published=publish(item);shown=preview(item)
                kept.append({'material':published,'firstSource':shown['sources'][0]})
        report['success']=True
    except Exception as error:
        report['error']={'type':'environment_precondition' if isinstance(error,EnvironmentPreconditionError)
                         else type(error).__name__,'message':str(error)}
    finally:
        preserve={item['material']['id'] for item in kept} if report['success'] and args.keep else set()
        for material_id,version in list(created.items()):
            if material_id in preserve:continue
            try:erase({'id':material_id,'version':version})
            except Exception as error:
                report['success']=False
                report.setdefault('cleanupErrors',[]).append({'materialId':material_id,'type':type(error).__name__})
        kept[:] = [item for item in kept if item['material']['id'] in created]
        report['remainingCreatedIds']=list(created)
        report['finishedUtc']=dt.datetime.now(dt.timezone.utc).isoformat()
        try:
            output_handle.write(json.dumps(redact_report(report,secrets),ensure_ascii=False,indent=2)+'\n')
            output_handle.flush()
        finally:
            session.close()
    print(json.dumps({'success':report['success'],'checks':len(report['checks']),
                      'failedChecks':sum(not x['passed'] for x in report['checks']),
                      'keptMaterials':len(kept),'report':str(args.output)},ensure_ascii=True))
    return 0 if report['success'] else 1


if __name__=='__main__':
    sys.exit(main())
