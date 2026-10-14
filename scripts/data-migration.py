"""Internal full SQL/S3 backup and restore. Python stdlib + project Java SDK only."""
import argparse, base64, datetime, hashlib, json, os, pathlib, re, shutil, subprocess, sys, tempfile, uuid, zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
IDENT = re.compile(r"^[a-zA-Z0-9_]{1,64}$")
AUTH = 'export MYSQL_PWD="$(cat /run/secrets/mysql_root_password)"; exec '
DUMP_OPTIONS = ['--single-transaction','--quick','--hex-blob','--no-tablespaces','--set-gtid-purged=OFF','--default-character-set=utf8mb4','--skip-comments','--skip-dump-date','--order-by-primary','--routines','--events','--triggers']

def run(argv, data=None):
    result=subprocess.run([str(x) for x in argv],input=data,capture_output=True)
    if result.returncode:
        # Tool commands use paths or mounted secrets, never literal passwords.
        raise RuntimeError(f"{pathlib.Path(str(argv[0])).name} failed ({result.returncode}): {result.stderr.decode('utf-8',errors='replace')[-3000:]}")
    return result.stdout

def ident(value):
    if not IDENT.fullmatch(value): raise ValueError('Invalid database/table identifier')
    return value

def sha(path):
    digest=hashlib.sha256()
    with open(path,'rb') as stream:
        for chunk in iter(lambda: stream.read(1024*1024),b''): digest.update(chunk)
    return digest.hexdigest()

def json_write(path,value):
    pathlib.Path(path).write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')

def query(container,sql):
    return run(['docker','exec','-i',container,'sh','-c',AUTH+'mysql -uroot --default-character-set=utf8mb4 --batch --raw --skip-column-names'],sql.encode('utf-8')).decode('utf-8').splitlines()

def databases(container):
    return query(container,"SELECT schema_name FROM information_schema.schemata WHERE schema_name='yanxu' OR schema_name LIKE 'yanxu\\_%' ORDER BY schema_name;")

def snapshot(container,db):
    ident(db)
    tables=query(container,f"SELECT table_name FROM information_schema.tables WHERE table_schema='{db}' AND table_type='BASE TABLE' ORDER BY table_name;")
    if not tables: raise ValueError(f'No tables in source: {db}')
    counts_sql=' UNION ALL '.join(f"SELECT '{ident(t)}', COUNT(*) FROM `{db}`.`{t}`" for t in tables)
    counts={row.split('\t')[0]:int(row.split('\t')[1]) for row in query(container,counts_sql+';')}
    result={'tables':counts}
    if 'flyway_schema_history' in tables:
        result['flyway']=[row.split('\t') for row in query(container,f'SELECT installed_rank,version,checksum,success FROM `{db}`.flyway_schema_history ORDER BY installed_rank;')]
    if 'meal_photos' in tables:
        result['photoReferences']=[{'key':bytes.fromhex(cols[0]).decode('utf-8'),'status':cols[1],'size':int(cols[2]),'sha256':cols[3]}
           for cols in (row.split('\t') for row in query(container,f'SELECT HEX(object_key),status,byte_size,sha256 FROM `{db}`.meal_photos ORDER BY id;'))]
    return result

def dump(container,db,destination):
    ident(db)
    target='/tmp/yanxu-migration-'+uuid.uuid4().hex+'.sql'
    try:
        run(['docker','exec',container,'sh','-c',AUTH+'mysqldump -uroot '+ ' '.join(DUMP_OPTIONS)+f' --result-file={target} {db}'])
        run(['docker','cp',f'{container}:{target}',destination])
    finally:
        run(['docker','exec',container,'rm','-f',target])

def java_runtime(jar_argument=None):
    java_home=os.environ.get('JAVA_HOME')
    executable=(pathlib.Path(java_home)/'bin/java.exe') if java_home else pathlib.Path(shutil.which('java') or 'java')
    if not executable.is_file() and pathlib.Path('X:/Java JDK 21/bin/java.exe').is_file(): executable=pathlib.Path('X:/Java JDK 21/bin/java.exe')
    javac=executable.with_name('javac.exe' if os.name=='nt' else 'javac')
    if not javac.is_file(): raise ValueError('JDK 21 is required; set JAVA_HOME')
    candidates=[pathlib.Path(jar_argument)] if jar_argument else list((ROOT/'backend/target').glob('*.jar'))
    candidates=[p for p in candidates if p.is_file() and not p.name.endswith('.original')]
    if not candidates: raise ValueError('Build the backend with Maven first, or pass --backend-jar')
    jar=max(candidates,key=lambda p:p.stat().st_mtime)
    version=sha(jar)
    runtime=ROOT/'.local/migration-runtime'/version
    lib=runtime/'lib'; classes=runtime/'classes'; source=ROOT/'scripts/PhotoTransfer.java'
    if not lib.is_dir():
        lib.mkdir(parents=True)
        with zipfile.ZipFile(jar) as archive:
            for name in archive.namelist():
                if name.startswith('BOOT-INF/lib/') and name.endswith('.jar'):
                    filename=pathlib.PurePosixPath(name).name
                    # All SDK transitive dependencies from the built project, no downloads.
                    with archive.open(name) as src, open(lib/filename,'wb') as dst: shutil.copyfileobj(src,dst)
    stamp=classes/'source.sha256'
    if not stamp.is_file() or stamp.read_text()!=sha(source):
        classes.mkdir(parents=True,exist_ok=True)
        run([javac,'-encoding','UTF-8','-cp',str(lib/'*'),'-d',classes,source])
        stamp.write_text(sha(source))
    return executable,os.pathsep.join([str(classes),str(lib/'*')])

def photos(args,mode,directory,bucket=None):
    java,cp=java_runtime(args.backend_jar)
    return run([java,'-cp',cp,'PhotoTransfer',mode,args.endpoint,bucket or args.bucket,args.credentials,directory]).decode().strip()

def photo_inventory(directory):
    result=[]
    for line in (directory/'inventory.tsv').read_text(encoding='utf-8').splitlines():
        key,filename,digest,size,mime=line.split('\t')
        if not re.fullmatch(r'[a-f0-9]{64}\.bin',filename): raise ValueError('Invalid photo filename')
        result.append({'key':base64.b64decode(key).decode(),'file':'photos/objects/'+filename,'sha256':digest,'size':int(size),'contentType':base64.b64decode(mime).decode()})
    return result

def references_ok(snapshots,objects):
    by_key={item['key']:item for item in objects}
    checked=0
    for name,state in snapshots.items():
        for ref in state.get('photoReferences',[]):
            if ref['status']=='DELETED': continue
            obj=by_key.get(ref['key'])
            if not obj or obj['sha256']!=ref['sha256'] or obj['size']!=ref['size']:
                raise ValueError(f'Active photo reference does not match stored object in {name}')
            checked+=1
    return checked

def checksums(directory):
    files=sorted(p for p in directory.rglob('*') if p.is_file() and p.name!='checksums.sha256')
    (directory/'checksums.sha256').write_text(''.join(f'{sha(p)}  {p.relative_to(directory).as_posix()}\n' for p in files),encoding='utf-8')

def check_package(directory):
    if not (directory/'checksums.sha256').is_file(): raise ValueError('Missing checksums.sha256')
    listed=set()
    for line in (directory/'checksums.sha256').read_text(encoding='utf-8').splitlines():
        digest,name=line.split('  ',1)
        path=(directory/name).resolve()
        if not path.is_relative_to(directory.resolve()) or path.is_symlink(): raise ValueError('Unsafe package path')
        if not re.fullmatch('[a-f0-9]{64}',digest) or not path.is_file() or sha(path)!=digest: raise ValueError('Package checksum mismatch: '+name)
        listed.add(path)
    actual={p.resolve() for p in directory.rglob('*') if p.is_file() and p.name!='checksums.sha256'}
    if actual!=listed: raise ValueError('Package contains unlisted or missing files')
    manifest=json.loads((directory/'manifest.json').read_text(encoding='utf-8'))
    if manifest['formatVersion']!=1: raise ValueError('Unsupported package version')
    references_ok({name:info['snapshot'] for name,info in manifest['databases'].items()},manifest['photos']['objects'])
    for name,info in manifest['databases'].items():
        ident(name)
        if info['sqlFile']!=f'sql/{name}.sql' or sha(directory/info['sqlFile'])!=info['sha256']: raise ValueError('Invalid SQL manifest')
    if photo_inventory(directory/'photos')!=manifest['photos']['objects']: raise ValueError('Photo manifest does not match inventory')
    return manifest

def backup(args):
    if not args.writers_stopped: raise ValueError('Stop backend/apps/jobs first, then pass --writers-stopped')
    destination=pathlib.Path(args.output).resolve()
    if destination.exists(): raise ValueError('Backup destination already exists; choose a new directory')
    dbs=args.databases.split(',') if args.databases else databases(args.container)
    if not dbs: raise ValueError('No application databases found')
    for db in dbs:
        ident(db)
        if db not in databases(args.container): raise ValueError('Source database not found: '+db)
        engines=query(args.container,f"SELECT DISTINCT engine FROM information_schema.tables WHERE table_schema='{db}' AND table_type='BASE TABLE';")
        if engines!=['InnoDB']: raise ValueError('Only all-InnoDB snapshots are supported')
    staging=destination.with_name(destination.name+'.partial')
    if staging.exists(): raise ValueError('A previous partial backup exists; inspect it before retrying')
    (staging/'sql').mkdir(parents=True)
    manifest={'formatVersion':1,'usage':'INTERNAL_TEAM_ONLY','createdAt':datetime.datetime.now(datetime.timezone.utc).isoformat(),'databaseServer':query(args.container,'SELECT VERSION();')[0], 'databases':{},'photos':{'sourceBucket':args.bucket},'excluded':['MySQL system schemas/users/passwords','local secrets','Redis cache','unuploaded device photos and preferences']}
    before={db:snapshot(args.container,db) for db in dbs}
    for db in dbs:
        path=staging/'sql'/f'{db}.sql'; dump(args.container,db,path)
        manifest['databases'][db]={'sqlFile':f'sql/{db}.sql','sha256':sha(path),'size':path.stat().st_size,'snapshot':before[db]}
        print('SQL_EXPORTED '+db,flush=True)
    print(photos(args,'export',staging/'photos'),flush=True)
    objects=photo_inventory(staging/'photos')
    manifest['photos']['objects']=objects
    manifest['photos']['activeReferencesVerified']=references_ok(before,objects)
    after={db:snapshot(args.container,db) for db in dbs}
    if before!=after: raise ValueError('Data changed during backup; stop writers and make a new backup')
    manifest['completedAt']=datetime.datetime.now(datetime.timezone.utc).isoformat()
    json_write(staging/'manifest.json',manifest); checksums(staging); check_package(staging)
    staging.rename(destination)
    print(json.dumps({'backup':str(destination),'databases':len(dbs),'objects':len(objects),'activeReferences':manifest['photos']['activeReferencesVerified']},ensure_ascii=False),flush=True)

def restore(args):
    directory=pathlib.Path(args.package).resolve(); manifest=check_package(directory)
    if not args.prefix or not args.prefix.startswith(('yanxu_import_','yanxu_check_')): raise ValueError('Use a new yanxu_import_ or yanxu_check_ prefix')
    selected=args.databases.split(',') if args.databases else list(manifest['databases'])
    if not selected or len(set(selected))!=len(selected): raise ValueError('Invalid database selection')
    mapping={source:ident(args.prefix+source) for source in selected}
    if any(source not in manifest['databases'] for source in selected): raise ValueError('Source not in backup')
    if set(mapping.values()) & set(query(args.container,'SHOW DATABASES;')): raise ValueError('Target database already exists; refusing overwrite')
    if args.bucket==manifest['photos']['sourceBucket']: raise ValueError('Use a new photo bucket, not the source bucket')
    print(photos(args,'probe-new',directory/'photos'),flush=True)
    report={'status':'IN_PROGRESS','package':str(directory),'databases':mapping,'bucket':args.bucket}
    report_path=ROOT/'.local'/('migration-restore-'+uuid.uuid4().hex+'.json'); json_write(report_path,report)
    for source,target in mapping.items():
        query(args.container,f'CREATE DATABASE `{target}` CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;')
        path=directory/manifest['databases'][source]['sqlFile']
        # Binary docker cp avoids PowerShell UTF-16 redirection; input is never shell-expanded.
        remote='/tmp/yanxu-migration-'+uuid.uuid4().hex+'.sql'
        try:
            run(['docker','cp',path,f'{args.container}:{remote}'])
            run(['docker','exec',args.container,'sh','-c',AUTH+f'mysql -uroot --default-character-set=utf8mb4 {target} < {remote}'])
        finally: run(['docker','exec',args.container,'rm','-f',remote])
        if snapshot(args.container,target)!=manifest['databases'][source]['snapshot']: raise ValueError('Restored table counts/Flyway/photo references differ: '+target)
        with tempfile.TemporaryDirectory(prefix='yanxu-verify-') as temporary:
            exported=pathlib.Path(temporary)/'verified.sql'; dump(args.container,target,exported)
            if sha(exported)!=manifest['databases'][source]['sha256']: raise ValueError('Restored SQL contents differ: '+target)
        if args.grant_app_user: query(args.container,f"GRANT ALL PRIVILEGES ON `{target}`.* TO 'yanxu'@'%';")
        print('SQL_RESTORE_VERIFIED '+target,flush=True)
    print(photos(args,'import',directory/'photos'),flush=True)
    print(photos(args,'verify',directory/'photos'),flush=True)
    report['status']='VERIFIED'; report['completedAt']=datetime.datetime.now(datetime.timezone.utc).isoformat()
    report['verification']='All table counts, Flyway rows, canonical SQL SHA-256 and S3 bytes/content types match'
    json_write(report_path,report)
    print(json.dumps({'report':str(report_path),**report},ensure_ascii=False),flush=True)

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('mode',choices=['inspect','backup','verify','restore'])
    parser.add_argument('--container',default='yanxu-mysql-1')
    parser.add_argument('--endpoint',default='http://127.0.0.1:8333')
    parser.add_argument('--bucket',default='yanxu-private-photos')
    parser.add_argument('--credentials',default=str(ROOT/'.local'))
    parser.add_argument('--backend-jar')
    parser.add_argument('--databases')
    parser.add_argument('--output'); parser.add_argument('--package'); parser.add_argument('--prefix')
    parser.add_argument('--grant-app-user',action='store_true')
    parser.add_argument('--writers-stopped',action='store_true')
    args=parser.parse_args()
    if args.mode=='inspect':
        print(json.dumps({db:{'tables':len(state['tables']),'rows':sum(state['tables'].values()),'profiles':state['tables'].get('person_profiles',0),'meals':state['tables'].get('meals',0),'photos':state['tables'].get('meal_photos',0),'flywayVersion':state.get('flyway',[['','none']])[-1][1]} for db in databases(args.container) for state in [snapshot(args.container,db)]},ensure_ascii=False,indent=2))
    elif args.mode=='backup':
        if not args.output: parser.error('--output is required')
        backup(args)
    elif args.mode=='restore':
        if not args.package or not args.prefix: parser.error('--package and --prefix are required')
        restore(args)
    else:
        if not args.package: parser.error('--package is required')
        manifest=check_package(pathlib.Path(args.package).resolve()); print(json.dumps({'packageIntegrity':'OK','databases':len(manifest['databases']),'photos':len(manifest['photos']['objects'])}))

if __name__=='__main__':
    try: main()
    except Exception as error:
        print('MIGRATION_FAILED: '+str(error),file=sys.stderr); sys.exit(1)
