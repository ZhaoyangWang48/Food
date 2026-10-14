const fs=require('node:fs');
const path=require('node:path');
const crypto=require('node:crypto');
const sharp=require('sharp');
const project=path.resolve(__dirname,'../..');
const src=path.resolve(process.argv[2]||path.join(project,'design-assets/cooking-tools-v2-originals'));
const dst=path.resolve(process.argv[3]||path.join(project,'.local/assets-generated'));
(async()=>{
 fs.mkdirSync(dst,{recursive:true});
 const manifest=[];
 for(const name of fs.readdirSync(src).filter(x=>/^cooking_[a-z]+_tools_v2\.png$/.test(x)).sort()){
  const output=name.replace('.png','.webp');
  await sharp(path.join(src,name)).resize({width:768,height:768,fit:'inside',withoutEnlargement:true})
   .webp({quality:90,alphaQuality:100,effort:6}).toFile(path.join(dst,output));
  const meta=await sharp(path.join(dst,output)).metadata();
  if(!meta.hasAlpha||Math.max(meta.width,meta.height)>768)throw Error('Encoding invariant failed: '+name);
  const buffer=fs.readFileSync(path.join(dst,output));
  manifest.push({asset:output,bytes:buffer.length,width:meta.width,height:meta.height,
   sha256:crypto.createHash('sha256').update(buffer).digest('hex'),originalAsset:name,
   originalSha256:crypto.createHash('sha256').update(fs.readFileSync(path.join(src,name))).digest('hex'),
   tool:'built-in image_gen; deployment encoding with sharp quality90 alphaQuality100',
   transparent:true,purpose:'generic cooking action, tools only, no ingredients'});
 }
 fs.writeFileSync(path.join(dst,'cooking-tools-v2-manifest.json'),JSON.stringify(manifest,null,2)+'\n');
 console.log(JSON.stringify({count:manifest.length,output:dst,bytes:manifest.reduce((s,x)=>s+x.bytes,0)}));
})().catch(error=>{console.error(error.message);process.exitCode=1;});
