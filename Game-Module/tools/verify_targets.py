"""Read original DEX declarations, not JADX aliases. Offline only, standard library."""
import argparse
import hashlib
import json
from pathlib import Path
import struct
import zipfile

ROOT = Path(__file__).resolve().parents[1]

class Dex:
    def __init__(self, data):
        self.d = data
        assert data.startswith(b'dex\n'), 'Not DEX'
        count, offset = self.u32(56), self.u32(60)
        self.strings = []
        for i in range(count):
            at = self.u32(offset + 4*i)
            _, at = self.uleb(at)
            end = data.index(0, at)
            self.strings.append(data[at:end].decode('utf-8', errors='replace'))
        self.types = [self.strings[self.u32(self.u32(68)+4*i)] for i in range(self.u32(64))]
        self.protos = []
        for i in range(self.u32(72)):
            at = self.u32(76)+12*i
            params = self.u32(at+8)
            args = '' if not params else ''.join(self.types[self.u16(params+4+2*j)] for j in range(self.u32(params)))
            self.protos.append('('+args+')'+self.types[self.u32(at+4)])
        self.method_ids = []
        for i in range(self.u32(88)):
            at = self.u32(92)+8*i
            self.method_ids.append((self.types[self.u16(at)], self.strings[self.u32(at+4)], self.protos[self.u16(at+2)]))
        self.field_ids = []
        for i in range(self.u32(80)):
            at = self.u32(84)+8*i
            self.field_ids.append((self.types[self.u16(at)], self.strings[self.u32(at+4)], self.types[self.u16(at+2)]))
        self.methods, self.fields, self.supers = {}, {}, {}
        for i in range(self.u32(96)):
            at = self.u32(100)+32*i
            parent = self.u32(at+8)
            self.supers[self.types[self.u32(at)]] = self.types[parent] if parent != 0xffffffff else None
            cursor = self.u32(at+24)
            if not cursor: continue
            counts = []
            for _ in range(4):
                n, cursor = self.uleb(cursor); counts.append(n)
            for n in counts[:2]:
                idx = 0
                for _ in range(n):
                    delta, cursor = self.uleb(cursor); idx += delta
                    flags, cursor = self.uleb(cursor)
                    self.fields[self.field_ids[idx]] = flags
            for n in counts[2:]:
                idx = 0
                for _ in range(n):
                    delta, cursor = self.uleb(cursor); idx += delta
                    flags, cursor = self.uleb(cursor)
                    _, cursor = self.uleb(cursor)
                    self.methods[self.method_ids[idx]] = flags
    def u16(self, at): return struct.unpack_from('<H', self.d, at)[0]
    def u32(self, at): return struct.unpack_from('<I', self.d, at)[0]
    def uleb(self, at):
        value, shift = 0, 0
        while True:
            n = self.d[at]; at += 1
            value |= (n & 127) << shift
            if not n & 128: return value, at
            shift += 7
            if shift > 35: raise ValueError('invalid ULEB128')

def descriptor(name): return 'L'+name.replace('.', '/')+';'

class Artifact:
    def __init__(self, path):
        self.path = path
        self.sha = hashlib.sha256(path.read_bytes()).hexdigest()
        self.methods, self.fields, self.supers = {}, {}, {}
        with zipfile.ZipFile(path) as z:
            for n in z.namelist():
                if n.startswith('classes') and n.endswith('.dex'):
                    d = Dex(z.read(n))
                    self.methods.update(d.methods); self.fields.update(d.fields); self.supers.update(d.supers)

def main():
    default_apks = ROOT/'vgu-resources/apk' if (ROOT/'vgu-resources/apk').exists() else ROOT.parent/'investigation_game_20261021/apks'
    default_services = ROOT/'vgu-resources/framework/vivo-services.jar' if (ROOT/'vgu-resources/framework/vivo-services.jar').exists() else ROOT/'research/vivo-services.jar'
    default_vivo_fw = ROOT/'vgu-resources/framework/vivo-framework.jar' if (ROOT/'vgu-resources/framework/vivo-framework.jar').exists() else ROOT/'research/vivo-framework.jar'
    default_aosp_fw = ROOT/'vgu-resources/framework/framework.jar' if (ROOT/'vgu-resources/framework/framework.jar').exists() else None
    parser = argparse.ArgumentParser()
    parser.add_argument('--apks', type=Path, default=default_apks)
    parser.add_argument('--services', type=Path, default=default_services)
    parser.add_argument('--vivo-framework', type=Path, default=default_vivo_fw)
    parser.add_argument('--framework', type=Path, default=default_aosp_fw)
    args = parser.parse_args()
    cube = Artifact(args.apks/'com.vivo.gamecube/base.apk')
    watch_apk = args.apks/'com.vivo.gamewatch/GameWatch.apk'
    if not watch_apk.exists(): watch_apk = args.apks/'com.vivo.gamewatch/split-1.apk'
    watch = Artifact(watch_apk)
    framework = Artifact(args.services)
    vivo_fw = Artifact(args.vivo_framework)
    aosp_fw = Artifact(args.framework) if args.framework and args.framework.exists() else None
    checks = []
    def method(artifact, cls, name, proto, static=None):
        key = (descriptor(cls), name, proto)
        flags = artifact.methods.get(key)
        good = flags is not None and (static is None or bool(flags & 8) == static)
        checks.append({'kind':'method', 'class':cls, 'name':name, 'prototype':proto, 'passed':good})
    def field(artifact, cls, name, typ, static=None):
        flags = artifact.fields.get((descriptor(cls), name, typ))
        good = flags is not None and (static is None or bool(flags & 8) == static)
        checks.append({'kind':'field', 'class':cls, 'name':name, 'type':typ, 'passed':good})
    S, C = 'Ljava/lang/String;', 'Landroid/content/Context;'
    F = descriptor('com.vivo.common.supportlist.pojo.ConfiguredFunction')
    Q = descriptor('com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.model.QuickSwitchItemType')
    I = descriptor('com.vivo.gameassistant.frameinterpolation.FrameInterpolationState')
    for name in ['d0','F0']: method(cube,'com.vivo.gameassistant.utils.f0', name, '('+F+S+')Z', True)
    method(cube,'com.vivo.gameassistant.utils.f0','G0','('+Q+S+')Z',True)
    method(cube,'com.vivo.gameassistant.utils.f0','k0','('+S+')Z',True)
    method(cube,'com.vivo.gameassistant.utils.f0','S0','('+C+S+')Z',True)
    method(cube,'com.vivo.gameassistant.superresolution.i','K0','('+S+'Z)V')
    sr = 'com.vivo.gameassistant.superresolution.i'
    method(cube,sr,'l1','(I)Z')
    method(cube,sr,'t1','(IZ)V')
    method(cube,sr,'w1','('+C+S+'ZZ)Z')
    method(cube,sr,'v1','('+C+S+'ZZ)Z')
    method(cube,sr,'a1','(I)Z')
    method(cube,sr,'J1','(I'+S+')V')
    method(cube,sr,'n1','(I)V')
    for name in ['P0','O0']: method(cube,sr,name,'()V')
    field(cube,sr,'a',C)
    field(cube,sr,'k',S)
    field(cube,sr,'C','D')
    for name in ['b','l']: field(cube,sr,name,'Z')
    field(cube,sr,'z',descriptor('com.vivo.gameassistant.superresolution.a'))
    panel = 'com.vivo.gameassistant.homegui.sideslide.panels.qchip.CommonSuperResolutionFrameView'
    field(cube,sr,'q',descriptor(panel))
    method(cube,panel,'c','('+C+')V')
    method(cube,panel,'g','(I)V')
    field(cube,panel,'a','I')
    field(cube,panel,'f','Landroid/widget/LinearLayout;')
    method(cube,'com.vivo.gameassistant.superresolution.o','<init>','()V')
    method(cube,'com.vivo.gameassistant.superresolution.a','p','(Ln8/e;)V')
    prefs = 'com.vivo.common.utils.f0'
    method(cube,prefs,'h','()'+descriptor(prefs),True)
    for name in ['e','f']: method(cube,prefs,name,'('+C+S+')I')
    method(cube,prefs,'m','('+C+S+'I)Z')
    method(cube,prefs,'l','('+C+S+'I)Z')
    method(cube,'com.vivo.gameassistant.utils.d0','a','()Lcom/vivo/gameassistant/utils/d0;',True)
    method(cube,'com.vivo.gameassistant.utils.d0','b','(Ljava/lang/Object;Z)V')
    method(cube,'com.vivo.common.algorithem.b','f','('+C+S+S+')Z',True)
    method(cube,'com.vivo.gameassistant.o','x0','()'+descriptor(sr))
    method(cube,'com.vivo.gameassistant.superresolution.m','f','('+S+')Z')
    method(cube,'com.vivo.common.utils.f0','j','('+C+S+')Z')
    method(cube,'com.vivo.gameassistant.frameinterpolation.h','a1','()Z')
    method(cube,'com.vivo.gameassistant.frameinterpolation.h','f0','('+I+S+')I')
    method(cube,'com.vivo.gameassistant.frameinterpolation.h','J0','()V')
    field(cube,'com.vivo.gameassistant.frameinterpolation.h','F','I')
    method(cube,'l9.a','c','()I')
    method(cube,'l9.a','l','(I)V')
    field(cube,'l9.a','e','Ljava/lang/Float;')
    method(cube,'l9.b','f','(Z)Ljava/lang/Float;')
    method(cube,'l9.b','g','()Z')
    method(cube,'m9.j','s','('+S+')'+descriptor('com.vivo.common.frameintersupportlist.entity.a'))
    method(cube,'m9.j','<init>','()V')
    for name in ['k','l']: method(cube,'com.vivo.gameassistant.frameinterpolation.k',name,'('+S+')Lq8/b;',True)
    method(cube,'m9.d','l','(IIII'+I+')V')
    method(cube,'com.vivo.common.utils.j0','b','('+C+'ZIIII)V',True)
    method(cube,'com.vivo.gameassistant.frameinterpolation.i','e','()Lcom/vivo/gameassistant/frameinterpolation/i;',True)
    method(cube,'com.vivo.gameassistant.frameinterpolation.i','h','(IIII)V')
    method(cube,'com.vivo.gameassistant.o','V','()Lcom/vivo/gameassistant/o;',True)
    method(cube,'com.vivo.gameassistant.o','O0','()'+S)
    method(cube,'q8.b','<init>','()V')
    method(cube,'q8.b','l','(I)V'); method(cube,'q8.b','m','(Z)V')
    method(cube,'s7.b','<init>','(III)V')
    method(cube,'com.vivo.common.frameintersupportlist.entity.a','<init>', '('+S*3+'IZLjava/util/List;Ljava/util/List;Ljava/util/Map;DDII)V')
    method(cube,'com.vivo.common.frameintersupportlist.entity.a','k','()'+S)
    method(cube,'n8.e','<init>','('+S*3+'IIIIIDDDDIIII'+S+')V')
    method(cube,'n8.e','p','()'+S)
    for name in ['h','i']: field(cube,'com.vivo.gameassistant.AssistantUIService',name,'Ljava/util/List;',True)
    rr = 'com.vivo.gameassistant.homegui.sideslide.panels.performance.refreshrate.RefreshRateView'
    method(cube,rr,'d','()V')
    field(cube,rr,'c','Ljava/util/HashMap;')
    field(cube,rr,'d','[Ljava/lang/String;')
    field(cube,rr,'i','Z')
    for name in ['O','X0','E1','G1','t1','c0']: method(cube,'com.vivo.common.a',name,'()Z')
    method(cube,'com.vivo.common.a','C1','('+C+')Z')
    method(cube,'com.vivo.common.gamemanipulation.a','a','()[Ljava/lang/String;',True)
    method(cube,'com.vivo.common.gamemanipulation.a','b','('+S+')Z',True)
    method(cube,'com.vivo.common.utils.l','E2','()Z',True)
    method(cube,'com.vivo.common.utils.l','N0','()Ljava/util/List;',True)
    method(cube,'com.vivo.gameassistant.gamemanipulation.e','h','('+S+')Z')
    manip_view = 'com.vivo.gameassistant.gamemanipulation.widget.GameManipulationView'
    method(cube,manip_view,'getTabData','()Ljava/util/List;')
    field(cube,manip_view,'a',C)
    field(cube,manip_view,'d',descriptor('com.vivo.gameassistant.gamemanipulation.widget.TouchAdjustmentView'))
    field(cube,manip_view,'h',S)
    tab_item = 'com.vivo.gameassistant.gamemanipulation.widget.e'
    method(cube,tab_item,'<init>','('+S+'I)V')
    method(cube,tab_item,'b','()I')
    touch_adj = 'com.vivo.gameassistant.gamemanipulation.widget.TouchAdjustmentView'
    method(cube,touch_adj,'n','(I)Z')
    field(cube,touch_adj,'H',descriptor('com.vivo.common.gamemanipulation.bean.GameManipulationBean'))
    method(cube,'com.vivo.common.gamemanipulation.bean.GameManipulationBean','isCDMType','()Z')
    base_frag = 'com.vivo.gamecube.bussiness.manipulation.BaseViewPageFragment'
    field(cube,base_frag,'a',C)
    method(cube,base_frag,'h','(Ljava/util/List;)Ljava/util/List;')
    method(cube,'com.vivo.gamecube.bussiness.manipulation.SuperTouchFragment','l','()Lio/reactivex/k;')
    method(cube,'com.vivo.gamecube.bussiness.manipulation.TouchAdjustmentFragment','m','(Ljava/util/List;Ljava/util/List;)Ljava/util/List;')
    gm_item = 'com.vivo.gamecube.entity.GameManipulationSupportItem'
    method(cube,gm_item,'<init>','()V')
    method(cube,gm_item,'V','('+S+')V')
    sg_item = 'com.vivo.common.supportlist.pojo.SupportGameItem'
    for name in ['A','D']: method(cube,sg_item,name,'()'+S)
    for name in ['F','G']: method(cube,sg_item,name,'()Z')
    method(cube,sg_item,'z','()Landroid/graphics/Bitmap;')
    for name in ['O','R']: method(cube,sg_item,name,'('+S+')V')
    for name in ['K','Q']: method(cube,sg_item,name,'(Z)V')
    method(cube,sg_item,'M','(Landroid/graphics/Bitmap;)V')
    method(cube,'v9.d','i','('+S+')[I')
    field(cube,'y7.a','w','[I',True)
    sampling = 'com.vivo.gameassistant.homegui.sideslide.panels.performance.samplingrate.e'
    for name in ['e','a']: method(cube,sampling,name,'('+S+')Z')
    method(cube,sampling,'c','('+S+')I')
    field(cube,sampling,'d','Ljava/util/HashMap;')
    method(cube,'com.vivo.common.utils.o','j','()'+S,True)
    for name in ['b','d','e']: method(cube,'com.vivo.gameassistant.electronic.a',name,'()Z')
    method(cube,'com.vivo.gameassistant.utils.a','c','()Lcom/vivo/gameassistant/utils/a;',True)
    method(cube,'com.vivo.gameassistant.utils.a','b','('+S+')I')
    method(cube,'com.vivo.gameassistant.gamecustomsound.e','a','('+S+')Lcom/vivo/gameassistant/gamecustomsound/d;',True)
    D = descriptor('com.vivo.gameassistant.gamecustomsound.GameSoundDomesticGame')
    method(cube,'com.vivo.gameassistant.gamecustomsound.GameSoundDomesticGame','values','()['+D,True)
    for cls in [F,Q,I,D]: checks.append({'kind':'enum','class':cls,'passed':cube.supers.get(cls)=='Ljava/lang/Enum;'})
    method(cube,'com.vivo.gamedaemon.f','M0','('+S+')V')
    field(cube,'com.vivo.gamedaemon.h0','l','Ljava/util/List;',True)
    method(cube,'c9.i','<init>','('+C+'Lc9/l;'+S+')V')
    field(cube,'c9.i','e',S)
    field(cube,'c9.i','r',C)
    field(cube,'c9.i','p','I')
    method(cube,'c9.i','O','()V')
    method(cube,'c9.i$e','a','(Ljava/lang/Throwable;)V')
    field(cube,'c9.i$e','a','Lc9/i;')
    vh = 'com.vivo.gameassistant.changevoice.ChangeVoiceHomeView'
    method(cube,vh,'m','()Z')
    method(cube,vh,'w','(I)Z')
    method(cube,vh,'onClick','(Landroid/view/View;)V')
    field(cube,vh,'e',C)
    field(cube,vh,'s','Ljava/lang/Boolean;')
    if aosp_fw is not None:
        spm = 'android.hardware.SensorPrivacyManager'
        method(aosp_fw,spm,'showSensorUseDialog','(I)V')
        method(aosp_fw,spm,'showSensorUseDialogForPackageName','(I'+S+')V')
    method(watch,'e0.a','o','(I[I)I')
    method(watch,'e0.b','J','('+S+'I)Z',True)
    method(watch,'e0.b','O','(I)Z',True)
    method(watch,'e0.v','h','('+S+S+')V',True)
    method(watch,'e0.v','n','()Ljava/lang/Object;')
    method(watch,'e0.v','p','('+S+')Z')
    method(watch,'e0.v','v','('+S+')Z')
    for name in ['y','z']: method(watch,'e0.v',name,'(Z)'+S)
    field(watch,'e0.v','c','Z')
    method(watch,'s0.a','f','()V')
    field(watch,'s0.a','b',S)
    field(watch,'s0.a','g','Ljava/util/HashSet;')
    method(vivo_fw,'com.vivo.sensor.brightness.info.AutoList','isGameGryoPromotionWhiteList','('+S+')Z')
    ts_service = 'com.vivo.services.touchscreen.TouchScreenService'
    method(framework,ts_service,'isDownLatencyGame','('+S+')V')
    field(framework,ts_service,'mDownLatencyGameName','[Ljava/lang/String;',True)
    field(framework,ts_service,'mreduceBufTxActDown','Z',True)
    service = 'com.vivo.services.game.GameManagerService'
    method(framework,service,'systemReady','()V')
    field(framework,service,'mContext',C,False)
    for name in ['dispatchMEMCEnabled','dispatchVSREnabled','dispatchVAAEnabled']:
        method(framework,service,name,'('+S+'IIII)V')
    for path, stem in [('memc','MEMC'),('sr','VSR'),('vaa','VAA')]:
        base = 'com.vivo.services.game.'+path+'.'
        for api in ['Gles','Vulkan']:
            method(framework,base+stem+'Controller','is'+stem+api+'WhitelistApp','('+S+')Z')
            field(framework,base+stem+'Controller','SUPPORT_'+stem+'_'+api.upper(),'Z',True)
            method(framework,base+stem+'ConfigParser','support'+stem+api+'ForCurrentModel','('+S+')Z',True)
            method(framework,base+stem+'ConfigParser','support'+stem+api,'()Z',True)
    sr_controller = 'com.vivo.services.game.sr.VSRController'
    method(framework,sr_controller,'isVSRPostProcessingWhitelistApp','('+S+')Z')
    field(framework,sr_controller,'SUPPORT_VSR_POST_PROCESSING','Z',True)
    method(framework,'com.vivo.services.game.sr.VSRConfigParser','supportVSRPostProcessingForCurrentModel','('+S+')Z',True)
    method(framework,'com.vivo.services.game.sr.VSRConfigParser','supportVSRPostProcessing','()Z',True)
    memc = 'com.vivo.services.game.memc.'
    method(framework,memc+'MEMCController','getSdkGameTargetFps','('+S+'I)I')
    method(framework,memc+'MEMCController','updateNoErrorState','()V')
    field(framework,memc+'MEMCController','mCurMEMCPackage',S)
    field(framework,memc+'MEMCController','mCurMEMCPid','I')
    field(framework,memc+'MEMCController','mMEMCGlesRunning','I')
    field(framework,memc+'MEMCController','mMEMCVulkanRunning','I')
    field(framework,memc+'MEMCController','mNoError','Z')
    field(framework,memc+'MEMCController','mValues','[I')
    method(framework,memc+'MEMCConfigParser','getMEMCFpsForPackage','('+S+'IIDZ)Lcom/vivo/services/game/memc/MEMCConfigParser$MEMCFps;',True)
    method(framework,memc+'MEMCConfigParser$MEMCFps','<init>','(II)V')
    field(framework,memc+'MEMCConfigParser','MEMC_PACKAGE_FPS_CONFIGS','Ljava/util/HashMap;',True)
    # 0.2.3 voice preview native toast, crash guards, and collapse diagnostics
    method(cube,'com.vivo.gameassistant.m0','b','()Lcom/vivo/gameassistant/m0;',True)
    method(cube,'com.vivo.gameassistant.m0','g','('+S+')V')
    field(cube,'com.vivo.gameassistant.m0','a',C)
    method(cube,'c9.i','L','('+C+'Z)V')
    method(cube,'c9.i','f','()V')
    method(cube,'c9.i','a','()I')
    method(cube,'c9.i$f','a','(Lio/reactivex/m;)V')
    method(cube,'c9.i$d','accept','(Ljava/lang/Object;)V')
    method(cube,'c9.i$l','handleMessage','(Landroid/os/Message;)V')
    field(cube,'c9.i$l','b',descriptor('c9.i'))
    method(cube,'c9.m','e','(Landroid/view/ViewGroup;Landroid/view/ViewGroup$LayoutParams;)V')
    field(cube,'c9.m','a',C)
    vh = 'com.vivo.gameassistant.changevoice.ChangeVoiceHomeView'
    for name in ['o','p','u','d','s']: method(cube,vh,name,'()V')
    method(cube,vh,'b','(I)V')
    field(cube,vh,'d',descriptor('com.originui.widget.button.VButton'))
    field(cube,vh,'f',descriptor('c9.k'))
    method(cube,'com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.NewEdgeGameModeView','L','()V')
    method(cube,'com.vivo.gameassistant.homegui.sideslide.controlcenter.switches.view.EdgeSlideLayout','z','()V')
    method(cube,'ha.e','Q','()V')
    method(cube,'com.vivo.gameassistant.o','O','(I'+S+S+')V')
    method(cube,'com.vivo.gameassistant.o','P','(I'+S+S+')V')
    method(cube,'com.vivo.gameassistant.y','u','()V')
    # 0.2.4 voice preview MediaRecorder recovery/fallback, playback observability, and Context fallback
    field(cube,'c9.i','d','Landroid/os/Handler;')
    field(cube,'c9.i','j','Landroid/media/MediaRecorder;')
    field(cube,'c9.i','m',S)
    method(cube,'c9.i','P','(I)V')
    method(cube,'c9.i$a','a','(Ljava/lang/Throwable;)V')
    field(cube,'c9.i$a','a','Lc9/i;')
    method(cube,'c9.i$b','a','(Lio/reactivex/m;)V')
    field(cube,'c9.i$b','b','Lc9/i;')
    method(cube,'io.reactivex.d','onNext','(Ljava/lang/Object;)V')
    method(cube,'io.reactivex.d','onComplete','()V')
    field(cube,'com.vivo.gameassistant.AssistantUIService','f',C,True)
    # 0.2.5 OriginUI VDialog CN/EX theme fix and voice confirm dialog fallback
    method(cube,'b6.n','s','()Z',True)
    method(cube,'b6.n','l','()Z',True)
    method(cube,'com.originui.core.utils.w','u','()Z',True)
    method(cube,'com.originui.widget.dialog.a','e','('+C+')I',True)
    method(cube,'com.originui.widget.dialog.e','C','()I')
    field(cube,'com.originui.widget.dialog.R$style','Vigour_VDialog_Alert','I',True)
    method(cube,'com.vivo.gameassistant.utils.f0','k1','('+C+S+'I'+S+')Z',True)
    method(cube,vh,'v','()V')
    method(cube,vh,'t','()V')
    artifacts = [a for a in [cube,watch,framework,vivo_fw,aosp_fw] if a is not None]
    result = {'checks':checks, 'passed':sum(c['passed'] for c in checks), 'total':len(checks),
              'artifacts':[{'path':str(a.path),'sha256':a.sha} for a in artifacts],
              'scope':'Declared DEX method/field signatures and enum parents. Not runtime hook execution.'}
    output = ROOT/'dist/target-verification.json'
    output.parent.mkdir(exist_ok=True)
    output.write_text(json.dumps(result,indent=2)+'\n')
    for c in checks:
        if not c['passed']: print('MISSING:', c)
    print('Target DEX verification: %d/%d passed' % (result['passed'], result['total']))
    if result['passed'] != result['total']: raise SystemExit(1)

if __name__ == '__main__': main()
