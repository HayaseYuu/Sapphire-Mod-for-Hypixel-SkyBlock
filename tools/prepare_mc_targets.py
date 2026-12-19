"""Generate isolated Gradle projects for MC 26.2–26.4 from the current source.
Run with Python 3, then run Gradle 9.9.4 -p build/targets/26.x build (Java 25).
Only generated copies under build/targets receive the API adaptations.
"""
from pathlib import Path
import sys, shutil, re
root=Path(__file__).resolve().parents[1]
versions={'26.2':'0.161.2','26.3':'0.170.0','26.4':'0.169.4'}
for mc in sys.argv[1:] or versions:
    api=versions[mc]
    dest=root/'build'/'targets'/mc
    dest.mkdir(parents=True,exist_ok=True)
    for name in ['build.gradle','settings.gradle','LICENSE','THIRD_PARTY_NOTICES.md']:
        shutil.copyfile(root/name,dest/name)
    props=(root/'gradle.properties').read_text(encoding='utf8')
    for key,value in dict(minecraft_version=mc,loader_version='0.20.1' if mc=='26.4' else '0.19.5',loom_version='1.20.2',fabric_api_version=api+'+'+mc,version='1.5.0-perf+mc'+mc).items():
        props=re.sub('^'+key+'=.*$',key+'='+value,props,flags=re.M)
    (dest/'gradle.properties').write_text(props,encoding='utf8')
    for fixture in ['translation-review/enchantments/review-catalog.json','docs/vanilla-name-audit.json']:
        (dest/fixture).parent.mkdir(parents=True,exist_ok=True)
        shutil.copy2(root/fixture,dest/fixture)
    for folder in ['main','test']:
        source=root/'src'/folder
        for f in (source/'java').rglob('*.java'):
            out=dest/f.relative_to(root)
            out.parent.mkdir(parents=True,exist_ok=True)
            s=f.read_text(encoding='utf8')
            if mc=='26.2':
                if f.stem=='ItemTranslationService':
                    s=s.replace('import net.minecraft.network.chat.contents.PlainTextContents;\n\n', 'import net.minecraft.network.chat.contents.PlainTextContents;\nimport org.lwjgl.glfw.GLFW;\n').replace('InputConstants::isKeyDown','key->InputConstants.isKeyDown(Minecraft.getInstance().getWindow(),key)')
                prefix='GLFW.' if f.stem=='ItemTranslationService' else 'org.lwjgl.glfw.GLFW.'
                for side in ('LEFT','RIGHT'):
                    for key in ('CONTROL','SHIFT'):
                        s=s.replace('com.mojang.blaze3d.platform.InputConstants.KEY_'+side[0]+key, prefix+'GLFW_KEY_'+side+'_'+key)
            if mc=='26.4':
                if f.stem=='PlayerTabOverlayMixin':
                    s=s.replace('method="extractRenderState"', 'method="extractContents"')
                s=s.replace('.visit((', '.visitWithoutResult((')
                s=re.sub(r'extractRenderState\((GuiGraphicsExtractor \w+),int \w+,int \w+,float delta\)',r'extractRenderState(\1)',s)
                s=re.sub(r'super.extractRenderState\((\w+),\w+,\w+,delta\)',r'super.extractRenderState(\1)',s)
            if f.stem=='UntranslatedCollector':
                s=s.replace('26.3',mc)
            out.write_text(s,encoding='utf8')
        shutil.copytree(source/'resources',dest/'src'/folder/'resources',dirs_exist_ok=True,copy_function=shutil.copy2)
    meta=dest/'src/main/resources/fabric.mod.json'
    meta.write_text(meta.read_text(encoding='utf8').replace('>=0.19.5','>=0.20.0' if mc=='26.4' else '>=0.19.5').replace('>=26.3 <26.4','>='+mc+' <26.'+str(int(mc[-1])+1)),encoding='utf8')
