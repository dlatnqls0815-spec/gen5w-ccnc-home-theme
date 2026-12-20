import com.android.tools.smali.dexlib2.*;
import com.android.tools.smali.dexlib2.iface.*;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.immutable.*;
import com.android.tools.smali.dexlib2.builder.*;
import com.android.tools.smali.dexlib2.builder.instruction.*;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import java.io.File;
import java.util.*;

/** Narrow entry points for the pinned 1.0.4 binary (not identical to its source tree). */
public class ThemePatch {
    static final String PKG="Ldev/neev/ccnc_media/";
    static final Set<String> applied=new TreeSet<>();
    static final Map<String,Method> helpers=new HashMap<>();
    static BuilderInstruction call(String name,int first,int count) {
        Method ref=helpers.get(name);
        if(ref==null || ref.getParameters().size()!=count || !applied.add(name))
            throw new IllegalStateException(name);
        return new BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE,first,count,ref);
    }
    static Method patch(Method method) {
        String cls=method.getDefiningClass(), name=method.getName();
        if(method.getImplementation()==null)return method;
        MutableMethodImplementation code=new MutableMethodImplementation(method.getImplementation());
        int base=code.getRegisterCount()-method.getParameters().size()-1;
        if(cls.equals(PKG+"BottomMediaView;")){
            switch(name){
                case "onAttachedToWindow": code.addInstruction(0,call("attach",base,1));break;
                case "onDetachedFromWindow": code.addInstruction(0,call("detach",base,1));break;
                case "clearLive": code.addInstruction(0,call("reset",base,1));break;
                case "setMetadata":
                case "setProgress":
                case "setPlaying":
                    // Each of these methods has a free v0 at entry.
                    if(base<1)throw new IllegalStateException(name);
                    Label resume=code.newLabelForIndex(0);
                    code.addInstruction(0,call(name,base,method.getParameters().size()+1));
                    code.addInstruction(1,new BuilderInstruction11x(Opcode.MOVE_RESULT,0));
                    code.addInstruction(2,new BuilderInstruction21t(Opcode.IF_EQZ,0,resume));
                    code.addInstruction(3,new BuilderInstruction10x(Opcode.RETURN_VOID));
                    break;
                case "onTouchEvent":
                    for(int i=code.getInstructions().size()-1;i>=0;i--){
                        BuilderInstruction ins=code.getInstructions().get(i);
                        if(ins.getOpcode()!=Opcode.INVOKE_INTERFACE)continue;
                        String command=((MethodReference)((ReferenceInstruction)ins).getReference()).getName();
                        if(command.equals("next")||command.equals("previous"))
                            code.addInstruction(i,call(command,base,1));
                    }
                    break;
                default:return method;
            }
        } else if(cls.equals(PKG+"RouteBarView;") && name.equals("showRoute")){
            // Keep the remaining-time rotation, stripping only SOC and its icon.
            code.addInstruction(0,call("route",base+2,3));
            code.addInstruction(1,new BuilderInstruction11x(Opcode.MOVE_RESULT_OBJECT,base+2));
            code.addInstruction(2,new BuilderInstruction11n(Opcode.CONST_4,base+4,0));
        } else if(cls.equals(PKG+"CameraVisibilityObserver;") && name.equals("publish")){
            for(int i=0;i<code.getInstructions().size();i++){
                BuilderInstruction ins=code.getInstructions().get(i);
                if(ins.getOpcode()==Opcode.INVOKE_VIRTUAL &&
                    ((MethodReference)((ReferenceInstruction)ins).getReference()).getName().equals("sendBroadcast")){
                    BuilderInstruction35c send=(BuilderInstruction35c)ins;
                    if(send.getRegisterC()!=1||send.getRegisterD()!=0)throw new IllegalStateException("camera registers");
                    code.addInstruction(i+1,call("camera",0,2));
                    break;
                }
            }
        } else if(cls.equals(PKG+"NavigationHooks$11;") && name.equals("run")){
            // K8: keep the bar while the map is scrolled or a point is picked (the bar carries
            // those actions). Drop only the "not scrolling" test after Boolean.FALSE.equals(scrolling).
            int found=-1;
            List<BuilderInstruction> list=code.getInstructions();
            for(int i=0;i+2<list.size();i++){
                BuilderInstruction ins=list.get(i);
                if(ins.getOpcode()==Opcode.INVOKE_VIRTUAL && ins instanceof ReferenceInstruction
                        && ((MethodReference)((ReferenceInstruction)ins).getReference()).getDefiningClass().equals("Ljava/lang/Boolean;")
                        && ((MethodReference)((ReferenceInstruction)ins).getReference()).getName().equals("equals")){
                    if(found>=0)throw new IllegalStateException("scroll test twice");
                    if(list.get(i+1).getOpcode()!=Opcode.MOVE_RESULT||list.get(i+2).getOpcode()!=Opcode.IF_EQZ)
                        throw new IllegalStateException("scroll test shape");
                    found=i+2;
                }
            }
            if(found<0)throw new IllegalStateException("scroll test missing");
            code.replaceInstruction(found,new BuilderInstruction10x(Opcode.NOP));
            applied.add("keepWhileScrolling");
        } else if(cls.equals(PKG+"BottomBarSurface;") && name.equals("isCustomSplitBarVisible")){
            // v0 is free at entry: return K8Media.barVisible(this).
            code.addInstruction(0,call("barVisible",base,1));
            code.addInstruction(1,new BuilderInstruction11x(Opcode.MOVE_RESULT,0));
            code.addInstruction(2,new BuilderInstruction11x(Opcode.RETURN,0));
        } else if(cls.equals(PKG+"CustomSplitBarState;") && name.equals("report")){
            // static (Context,boolean): parameters start one register lower than an instance method.
            code.addInstruction(0,call("ack",base+1,2));
        } else if(cls.equals(PKG+"MapPointActions;") && name.equals("sample")){
            // K8 diagnostics: log GL state on entry and the recognition result after "row=found".
            List<BuilderInstruction> list=code.getInstructions();
            int store=-1;
            for(int i=0;i<list.size();i++){
                BuilderInstruction ins=list.get(i);
                if(ins.getOpcode()==Opcode.SPUT_OBJECT && ins instanceof ReferenceInstruction
                        && ((ReferenceInstruction)ins).getReference().toString().endsWith("->row:"+PKG+"MapPointActions$Row;")){
                    if(store>=0)throw new IllegalStateException("row store twice");
                    store=i;
                }
            }
            if(store<0)throw new IllegalStateException("row store missing");
            int found=((BuilderInstruction21c)list.get(store)).getRegisterA();
            code.addInstruction(store+1,call("mapFound",found,1));
            code.addInstruction(0,call("mapProbe",0,0));
        } else return method;
        return new ImmutableMethod(cls,name,method.getParameters(),method.getReturnType(),
            method.getAccessFlags(),method.getAnnotations(),method.getHiddenApiRestrictions(),code);
    }
    public static void main(String[] args)throws Exception{
        Opcodes op=Opcodes.forApi(19);
        List<ClassDef> out=new ArrayList<>();
        Set<String> own=new HashSet<>();
        for(ClassDef c:DexFileFactory.loadDexFile(new File(args[1]),op).getClasses()){
            out.add(c);own.add(c.getType());
            if(c.getType().equals(PKG+"K8Media;"))for(Method m:c.getMethods())helpers.put(m.getName(),m);
        }
        for(ClassDef c:DexFileFactory.loadDexFile(new File(args[0]),op).getClasses()){
            if(own.contains(c.getType())){
                if(!c.getType().equals(PKG+"Diagnostic;"))throw new IllegalStateException("duplicate "+c.getType());
                continue;
            }
            if(!Arrays.asList(PKG+"BottomMediaView;",PKG+"RouteBarView;",PKG+"CameraVisibilityObserver;",PKG+"BottomBarSurface;",PKG+"CustomSplitBarState;",PKG+"NavigationHooks$11;",PKG+"MapPointActions;").contains(c.getType())){
                out.add(c);continue;
            }
            List<Method> methods=new ArrayList<>();
            for(Method m:c.getMethods())methods.add(patch(m));
            out.add(new ImmutableClassDef(c.getType(),c.getAccessFlags(),c.getSuperclass(),c.getInterfaces(),
                    c.getSourceFile(),c.getAnnotations(),c.getFields(),methods));
        }
        if(applied.size()!=15)throw new IllegalStateException(applied.toString());
        DexPool.writeTo(args[2],new ImmutableDexFile(op,out));
    }
}
