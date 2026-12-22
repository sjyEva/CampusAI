"""Independent integrity and result check. Does not need Java or any original course slides."""
from pathlib import Path
from hashlib import sha256
import json, math, argparse
here=Path(__file__).resolve().parent
def load(p):
    return json.loads(p.read_text(encoding='utf8'))
cli=argparse.ArgumentParser(description=__doc__)
cli.add_argument('file',type=Path)
cli.add_argument('--reference',type=Path,help='Compare rankings, scores and controlled replies with this JSON file.')
args=cli.parse_args()
report=load(args.file)
reference=load(args.reference) if args.reference else report
if args.reference and not args.reference.is_file():
    raise SystemExit('Missing reference file')
env=report['environment']
def check(condition,where):
    if not condition:
        raise ValueError('Mismatch: '+str(where))
for f,key in [('dependencies.json','dependenciesSha256'),('Bench.java','harnessSha256')]:
    # Git checkouts and the original Windows run can differ in line endings.
    lf = (here/f).read_bytes().replace(b'\r\n', b'\n')
    forms = (lf, lf.replace(b'\n', b'\r\n'), lf.removesuffix(b'\n') + b'\r\n')
    check(env[key] in {sha256(content).hexdigest() for content in forms}, f)
src={name:{'sha256':v['sha256']} for name,v in reference['versions'].items()}
questions=reference['versions']['V1' if 'V1' in reference['versions'] else 'V3']['sets']['fixed']['rows']
check(env['hashes']['questions.json']=='db2a6a4c442d2098683d68290e97483720d581ac361c2aabe04665ee5863e616','frozen fixture')
check(set(report['versions'])=={'V1','V2','V3'} or
      (env.get('order')==['V3'] and set(report['versions'])=={'V3'}),'versions')
check(env['parameters']==reference['environment']['parameters'],'parameters')
for category in ('hashes','parsedHashes','chunkCounts'):
    for f,h in env[category].items():
        check(reference['environment'][category][f]==h,f)
def untimed(r):
    return {k:v for k,v in r.items() if k not in ('meanMs','p95Ms','timingsNs','samples')}
def verify_time(block,ns):
    check(all(isinstance(t,int) and t>0 for t in ns) and len(ns)==block['samples'],'samples')
    check(math.isclose(block['meanMs'],sum(ns)/len(ns)/1e6),'mean')
    check(math.isclose(block['p95Ms'],sorted(ns)[math.ceil(.95*len(ns))-1]/1e6),'p95')
count=0
for name,v in report['versions'].items():
    original=reference['versions'][name]
    check('fixed' in v['sets'] and set(v['sets'])<=set(original['sets']),name+' expected inputs')
    check(v['sha256']['docs/rag/evaluation/questions.json']==env['hashes']['questions.json'],name+' fixture digest')
    check((v['sets']['fixed']['hit1'],v['sets']['fixed']['hit3'],v['sets']['fixed']['empty'])==
          (29,30,7 if name=='V1' else 10),name+' fixed regression')
    if 'slides' in v['sets']:
        check(v['sets']['slides']['hit1']==v['sets']['slides']['hit3']==(4 if name=='V3' else 0),
              name+' slides regression')
    check([c['reason'] for c in v['claims']]=={
        'V1':['generated','generated','generated'],
        'V2':['generated','generated','invalid_citation'],
        'V3':['invalid_citation','generated','invalid_citation']}[name],name+' controlled behavior')
    check(v['claims']==original['claims'],name+' claims')
    check(all(v[k]==x for k,x in src[name].items()),name+' provenance')
    check([r['id'] for r in v['sets']['fixed']['rows']]==[q['id'] for q in questions],name+' IDs')
    for group,data in v['sets'].items():
        rows=data['rows']
        check(list(map(untimed,rows))==list(map(untimed,original['sets'][group]['rows'])),name+' '+group+' rows')
        check(len({r['id'] for r in rows})==len(rows),group+' unique IDs')
        check(len(rows)==data['total']==(40 if group=='fixed' else 4),name+' row count')
        ranks=[]
        empty=0
        ns=[]
        for r in rows:
            check(len(r['timingsNs'])==20 and len(r['top3'])<=3,r['id'])
            check(r['supported']==bool(r['gold']),r['id'])
            verify_time(r,r['timingsNs'])
            ns+=r['timingsNs']
            ids=[h['id'] for h in r['top3']]
            rank=min([ids.index(g)+1 for g in r['gold'] if g in ids],default=None)
            check(rank==r['rank'],r['id'])
            if r['supported']:
                ranks.append(rank)
            elif not ids:
                empty+=1
            if group=='slides':
                check(all('excerpt' not in hit for hit in r['top3']),r['id']+' privacy')
        verify_time(data,ns)
        count+=len(ns)
        check(len(ranks)==data['answerable'] and len(rows)-len(ranks)==data['unanswerable'],group+' denominators')
        check(ranks.count(1)==data['hit1'] and len(ranks)-ranks.count(None)==data['hit3'],group+' Hits')
        check(math.isclose(sum(1/r for r in ranks if r)/len(ranks),data['mrr3']),group+' MRR')
        check(empty==data['empty'],group+' empty')
        print(name,group,'ok')
print('PASS',count,'timed searches and',sum(len(v['claims']) for v in report['versions'].values()),'controlled responses')
