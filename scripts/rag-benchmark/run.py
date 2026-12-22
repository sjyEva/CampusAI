"""Repeat the frozen CampusAI retrieval experiment from local Git objects."""
from pathlib import Path
from hashlib import sha256
from datetime import datetime
import argparse, io, sys, json, math, os, platform, shutil, subprocess, tempfile, zipfile

ROOT=Path(__file__).resolve().parent
TAGS=('V1','V2','V3')
def digest(p):
    return sha256(p.read_bytes()).hexdigest()
def times(ns):
    return dict(meanMs=sum(ns)/len(ns)/1e6,p95Ms=sorted(ns)[math.ceil(.95*len(ns))-1]/1e6,samples=len(ns))
def summarize(rows):
    yes=[r for r in rows if r['supported']]
    no=[r for r in rows if not r['supported']]
    for r in rows:
        r['rank']=next((i for i,h in enumerate(r['top3'],1) if h['id'] in r['gold']),None)
        assert len(r['timingsNs'])==20
        r.update(times(r['timingsNs']))
    return dict(total=len(rows),answerable=len(yes),unanswerable=len(no),
        hit1=sum(r['rank']==1 for r in yes),hit3=sum(bool(r['rank']) for r in yes),
        mrr3=sum(1/r['rank'] for r in yes if r['rank'])/len(yes),
        empty=sum(not r['top3'] for r in no),**times([t for r in rows for t in r['timingsNs']]))
def readfile(p):
    return json.loads(p.read_text(encoding='utf8'))
def cpu():
    if os.name=='nt':
        import winreg
        with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE,r'HARDWARE\DESCRIPTION\System\CentralProcessor\0') as key:
            return winreg.QueryValueEx(key,'ProcessorNameString')[0].strip()
    return platform.processor()
def from_git(repo,ref,work):
    """Extract only the classes and fixture files needed by this benchmark."""
    git_env=os.environ.copy()
    def git(*opts):
        return subprocess.check_output(['git','-C',str(repo),*opts],env=git_env)
    revs=['1e81805fccd24eed0be4952fa423b98f7f7d5c2c','fa3da4a28c19f622ca89edf8288a0de0db53b012',
          git('rev-parse','--verify','--end-of-options',ref+'^{commit}').decode().strip()]
    base='backend/src/main/java/edu/campusai/rag/'
    classes=['Bm25Engine','CandidateEvidenceConstraints','DocumentParser','ModelGateway','StreamingClaimText']
    files=['docs/rag/evaluation/questions.json','docs/rag/samples/course-1-evaluation.txt','docs/rag/samples/course-2-evaluation.txt']
    manifest={}
    for tag,rev in zip(TAGS,revs):
        if tag=='V2': classes.append('ClaimQuantities')
        if tag=='V3': classes.append('CourseTerms')
        selected=[base+c+'.java' for c in classes]+files
        with zipfile.ZipFile(io.BytesIO(git('archive','--format=zip',rev,*selected))) as z:
            blobs={k:z.read(k) for k in selected}
        for k,content in blobs.items():
            path=work/('data' if k in files else tag)/Path(k).name
            path.parent.mkdir(exist_ok=True)
            if path.exists() and path.read_bytes()!=content:
                raise ValueError('Different question set or corpus: '+k)
            path.write_bytes(content)
        manifest[tag]=dict(commit=rev,sha256={k:sha256(v).hexdigest() for k,v in blobs.items()})
    return manifest

def main():
    if hasattr(sys.stdout,'reconfigure'):
        sys.stdout.reconfigure(encoding='utf8')
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--repo',type=Path,default=Path('.'),help='Read committed files directly from a local Git repository.')
    cli.add_argument('--v3',default='93ef78fabd34122440a23e8066750bc3d82a5c11',help='Git revision for V3. Pin a commit to keep reruns stable.')
    cli.add_argument('--check-inputs',action='store_true',help='Only verify source and dependency hashes, without running Java.')
    cli.add_argument('--current-only',action='store_true',
                     help='Measure V3 alone when parser changes make results incomparable with V1/V2.')
    cli.add_argument('--slides',type=Path,help='Directory containing all four PPTX files. Omit for fixed questions and citation checks only.')
    cli.add_argument('--m2',type=Path,default=Path.home()/'.m2/repository')
    cli.add_argument('--out',type=Path,default=Path('rerun.json'))
    args=cli.parse_args()
    if not args.check_inputs and args.out.exists():
        raise SystemExit('Keep previous measurements. Choose a new --out path.')
    deps=ROOT/'dependencies.json'
    jars=[]
    for name,expected in readfile(deps).items():
        jar=(args.m2/name).resolve()
        if not jar.is_file() or digest(jar)!=expected:
            raise SystemExit(f'Missing or changed Maven dependency: {name}')
        jars.append(str(jar))
    cp=os.pathsep.join(jars)
    selected=('V3',) if args.current_only else TAGS
    env=dict(start=datetime.now().astimezone().isoformat(timespec='seconds'),os=platform.platform(),arch=platform.machine(),
             cpu=cpu(),python=platform.python_version(),lucene='SmartChineseAnalyzer 9.12.3',
             dependenciesSha256=digest(deps),harnessSha256=digest(ROOT/'Bench.java'),
             javaArgs=['-Xms256m','-Xmx1024m','-Dfile.encoding=UTF-8'],order=list(selected))
    versions={}
    with tempfile.TemporaryDirectory(prefix='campus-rag-') as tmp:
        work=Path(tmp)
        manifest=from_git(args.repo,args.v3,work)
        shutil.copyfile(ROOT/'Bench.java',work/'Bench.java')
        for tag in selected:
            meta=manifest[tag]
            for key,h in meta['sha256'].items():
                path=work/(tag if key.endswith('.java') else 'data')/Path(key).name
                if digest(path)!=h: raise ValueError(key)
            if digest(work/'data/questions.json')!='db2a6a4c442d2098683d68290e97483720d581ac361c2aabe04665ee5863e616':
                raise ValueError('Frozen questions mismatch')
            if args.check_inputs:
                print(tag,meta['commit'],meta['sha256'])
                continue
            print(tag,'compiling',flush=True)
            dst='classes-'+tag
            files=sorted(str(p.relative_to(work)) for p in (work/tag).glob('*.java'))
            subprocess.run(['javac','-proc:none','-encoding','UTF-8','-cp',cp,'-d',dst,'Bench.java',*files],cwd=work,check=True)
            print(tag,'running',flush=True)
            subprocess.run(['java',*env['javaArgs'],'-cp',dst+os.pathsep+cp,'edu.campusai.rag.Bench',
                *([str(args.slides.resolve())] if args.slides else [])],cwd=work,check=True,stdout=subprocess.DEVNULL)
            raw=readfile(work/'run.json')
            (work/'run.json').unlink()
            for k in ('parameters','java','hashes','parsedHashes','chunkCounts'):
                if env.setdefault(k,raw[k])!=raw[k]: raise ValueError('Diverging inputs or configuration: '+k)
            sets={}
            for name in ('fixed','slides'):
                if name not in raw: continue
                rows=raw[name]
                counts={k:n for k,n in raw['chunkCounts'].items() if k in {r['file'] for r in rows}}
                data=summarize(rows)
                print(tag,name,data,flush=True)
                sets[name]=dict(**data,chunks=sum(counts.values()),chunkCounts=counts,rows=rows)
                if name=='fixed':
                    sets[name]['splits']={s:summarize([r for r in rows if r['split']==s]) for s in ('development','acceptance')}
                    if (data['total'],data['answerable'],data['unanswerable'])!=(40,30,10): raise ValueError(data)
                for r in rows:
                    if r['id'] in ('U03','C2-S15') or name=='slides':
                        print(r['id'],r['rank'],[(h['id'],h['coverage']) for h in r['top3']],flush=True)
            print([x['reason'] for x in raw['claims']],flush=True)
            versions[tag]=dict(**meta,sets=sets,claims=raw['claims'])
    if args.check_inputs:
        print('Source and dependency checks complete.')
        return
    env['finish']=datetime.now().astimezone().isoformat(timespec='seconds')
    report=dict(environment=env,versions=versions)
    args.out.parent.mkdir(parents=True,exist_ok=True)
    with args.out.open('x',encoding='utf8') as stream:
        json.dump(report,stream,ensure_ascii=False,indent=2)
        stream.write('\n')
    print('Finished:',args.out,flush=True)
if __name__=='__main__':
    main()
