package com.yanxu.android.ui.components.dining3d

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import com.yanxu.android.ui.components.DiningTheme
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.*

/** Public diagnostics describe successful GPU frames, not Compose text recompositions. */
data class Dining3DStatus(
    val ready: Boolean = false,
    val frameCount: Long = 0,
    val lastRenderedSeatCount: Int = 0,
    val lastRenderedTableCount: Int = 0,
    val lastDrawCallCount: Int = 0,
    val renderer: String = "",
    val lastError: String? = null
)
internal data class Table3D(val id:Int,val x:Float,val y:Float,val diameter:Float,val presence:Float)
internal data class Seat3D(val id:Int,val x:Float,val y:Float,val diameter:Float,val angle:Float,val radius:Float,val presence:Float)
internal data class Dining3DScene(val width:Float,val height:Float,val theme:DiningTheme,val style:String,val tables:List<Table3D>,val seats:List<Seat3D>)

/** A small EGL renderer, explicitly dirty-driven. All EGL/GL calls stay on this thread. */
internal class DiningGLRenderer(
    private val onFailure:(String)->Unit,
    private val onStatus:(Dining3DStatus)->Unit
) {
    private val worker=HandlerThread("Dining realtime 3D").apply{start()}
    private val queue=Handler(worker.looper)
    private val main=Handler(Looper.getMainLooper())
    private val closed=AtomicBoolean(false)
    private val latest=AtomicReference<Dining3DScene?>(null)
    private val statusRef=AtomicReference(Dining3DStatus())
    val status:Dining3DStatus get()=statusRef.get()
    private var display:EGLDisplay=EGL14.EGL_NO_DISPLAY
    private var context:EGLContext=EGL14.EGL_NO_CONTEXT
    private var eglSurface:EGLSurface=EGL14.EGL_NO_SURFACE
    private var window:Surface?=null
    private var texture:SurfaceTexture?=null
    private var w=0; private var h=0; private var frames=0L;private var draws=0
    private var materialProgram=0;private var shadowProgram=0
    private val meshes=linkedMapOf<String,GpuMesh>()
    private val view=FloatArray(16);private val projection=FloatArray(16);private val vp=FloatArray(16)
    private val model=FloatArray(16);private val inverse=FloatArray(16);private val normal=FloatArray(9);private val mvp=FloatArray(16)
    private val camera=floatArrayOf(1.35f,8.2f,5.6f)
    private val drawJob=Runnable{render()}
    private data class GpuMesh(val buffer:Int,val count:Int)
    private data class Material(val rgb:FloatArray,val roughness:Float=.45f,val metal:Float=0f,val kind:Float=0f)
    private data class Palette(val tabletop:Material,val fabric:Material,val frame:Material,val trim:Material,val accent:Material)
    private val porcelain=Material(floatArrayOf(.91f,.94f,.96f),.22f)
    private val silver=Material(floatArrayOf(.63f,.69f,.73f),.26f,.75f)
    private val white=Material(floatArrayOf(.94f,.96f,.97f),.43f)
    private val gold=Material(floatArrayOf(.72f,.57f,.30f),.29f,.70f)

    fun update(scene:Dining3DScene) {
        if(closed.get())return
        if(latest.getAndSet(scene)==scene)return
        queue.removeCallbacks(drawJob); queue.post(drawJob)
    }
    fun surfaceAvailable(surfaceTexture:SurfaceTexture,width:Int,height:Int) {
        if(closed.get())return
        queue.post{
            if(closed.get())return@post
            try {
                releaseGL()
                texture=surfaceTexture; w=width;h=height
                initialize(surfaceTexture)
                render()
            }catch(e:Throwable){fail(e)}
        }
    }
    fun resize(width:Int,height:Int) {
        if(!closed.get())queue.post{w=width;h=height;render()}
    }
    /** TextureView returns false so its SurfaceTexture survives until EGL has relinquished it. */
    fun surfaceDestroyed(surfaceTexture:SurfaceTexture) {
        queue.removeCallbacks(drawJob)
        val posted=queue.post{
            if(texture===surfaceTexture){releaseGL();texture=null}
            surfaceTexture.release()
        }
        if(!posted)surfaceTexture.release()
    }
    fun close() {
        if(!closed.compareAndSet(false,true))return
        queue.removeCallbacks(drawJob)
        queue.post { releaseGL();texture=null;worker.quitSafely() }
    }
    private fun initialize(surfaceTexture:SurfaceTexture) {
        display=acquireDisplay()
        fun choose(samples:Int):EGLConfig? {
            val attributes=intArrayOf(EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_ALPHA_SIZE,8,EGL14.EGL_DEPTH_SIZE,24,EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,EGL14.EGL_SAMPLE_BUFFERS,if(samples>0)1 else 0,EGL14.EGL_SAMPLES,samples,EGL14.EGL_NONE)
            val choices=arrayOfNulls<EGLConfig>(1);val number=IntArray(1)
            return if(EGL14.eglChooseConfig(display,attributes,0,choices,0,1,number,0)&&number[0]>0)choices[0] else null
        }
        val config=choose(4)?:choose(0)?:error("No supported EGL colour/depth configuration")
        context=EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE),0)
        check(context!=EGL14.EGL_NO_CONTEXT){"OpenGL ES 2 context unavailable"}
        window=Surface(surfaceTexture)
        eglSurface=EGL14.eglCreateWindowSurface(display,config,window,intArrayOf(EGL14.EGL_NONE),0)
        check(eglSurface!=EGL14.EGL_NO_SURFACE){"EGL window surface unavailable"}
        check(EGL14.eglMakeCurrent(display,eglSurface,eglSurface,context)){"EGL make-current failed"}
        materialProgram=program(VERTEX,MATERIAL_FRAGMENT);shadowProgram=program(SHADOW_VERTEX,SHADOW_FRAGMENT)
        listOf("cylinder" to DiningMeshes.cylinder(),"sphere" to DiningMeshes.sphere(),"ring" to DiningMeshes.torus(),"fineRing" to DiningMeshes.torus(.987f,.012f,96,12),"tabletop" to DiningMeshes.roundedTabletop(),"cushion" to DiningMeshes.cushion(),"back" to DiningMeshes.curvedBack(),"shadow" to DiningMeshes.shadowQuad()).forEach{(key,mesh)->
            check(mesh.isValid()){ "Invalid 3D mesh $key" }
            val id=IntArray(1);GLES20.glGenBuffers(1,id,0);GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,id[0])
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER,mesh.vertices.size*4,mesh.buffer(),GLES20.GL_STATIC_DRAW)
            meshes[key]=GpuMesh(id[0],mesh.vertexCount)
        }
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);GLES20.glDepthFunc(GLES20.GL_LEQUAL)
        GLES20.glEnable(GLES20.GL_CULL_FACE);GLES20.glCullFace(GLES20.GL_BACK);GLES20.glFrontFace(GLES20.GL_CCW)
        GLES20.glEnable(GLES20.GL_BLEND);GLES20.glBlendFuncSeparate(GLES20.GL_SRC_ALPHA,GLES20.GL_ONE_MINUS_SRC_ALPHA,GLES20.GL_ONE,GLES20.GL_ONE_MINUS_SRC_ALPHA)
        GLES20.glClearColor(0f,0f,0f,0f)
        checkGl("initialization")
    }
    private fun render() {
        if(closed.get()||eglSurface==EGL14.EGL_NO_SURFACE||w<=0||h<=0)return
        val scene=latest.get()?:return
        try {
            check(EGL14.eglMakeCurrent(display,eglSurface,eglSurface,context)){"Lost EGL surface"}
            GLES20.glViewport(0,0,w,h);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
            val sceneWidth=scene.width.coerceAtLeast(1f)/100f;val sceneHeight=scene.height.coerceAtLeast(1f)/100f
            val largest=scene.tables.maxOfOrNull{it.diameter/100f}?:2f
            val single=1f-(scene.tables.drop(1).maxOfOrNull{it.presence}?:0f).coerceIn(0f,1f)
            camera[1]=8.2f-1.35f*single
            Matrix.setLookAtM(view,0,camera[0],camera[1],camera[2],0f,largest*(.075f+.045f*single),0f,0f,1f,0f)
            val aspect=w.toFloat()/h
            var halfWidth=sceneWidth*(.51f-.045f*single);var halfHeight=sceneHeight*(.51f-.045f*single)
            if(single<.999f){
                val projectedHorizontalRadius=sqrt(view[0]*view[0]+view[8]*view[8])
                val projectedVerticalRadius=sqrt(view[1]*view[1]+view[9]*view[9])
                scene.tables.filter{it.presence>.001f}.forEach{t->
                    val x=(t.x-scene.width/2)/100;val z=(t.y-scene.height/2)/100;val d=t.diameter/100
                    val radius=d*.53f*t.presence
                    val projectedX=view[0]*x+view[8]*z+view[12]
                    val projectedFloorY=view[1]*x+view[9]*z+view[13]
                    halfWidth=max(halfWidth,(abs(projectedX)+radius*projectedHorizontalRadius)*1.025f)
                    val low=projectedFloorY-radius*projectedVerticalRadius
                    val high=projectedFloorY+radius*projectedVerticalRadius+d*.335f*t.presence*view[5]
                    halfHeight=max(halfHeight,max(abs(low),abs(high))*1.025f)
                }
            }
            // Fit actual animated chair volumes too: a fixed floor-centred camera can clip a
            // tall rear back even when every table centre lies inside the viewport.
            var minX=Float.POSITIVE_INFINITY;var maxX=Float.NEGATIVE_INFINITY
            var minY=Float.POSITIVE_INFINITY;var maxY=Float.NEGATIVE_INFINITY
            fun include(x:Float,y:Float,z:Float){
                val px=view[0]*x+view[4]*y+view[8]*z+view[12]
                val py=view[1]*x+view[5]*y+view[9]*z+view[13]
                minX=min(minX,px);maxX=max(maxX,px);minY=min(minY,py);maxY=max(maxY,py)
            }
            scene.tables.filter{it.presence>.001f}.forEach{t->
                val x=(t.x-scene.width/2)/100;val z=(t.y-scene.height/2)/100
                val d=t.diameter/100*(.85f+.15f*t.presence)
                repeat(24){i->
                    val angle=2*PI*i/24
                    val tx=x+cos(angle).toFloat()*d*.306f;val tz=z+sin(angle).toFloat()*d*.306f
                    include(tx,0f,tz);include(tx,d*.278f,tz)
                }
                for(dx in listOf(-.1f,.1f))for(dz in listOf(-.1f,.1f))
                    include(x+dx*d,.412f*d,z+dz*d)
            }
            scene.seats.filter{it.presence>.001f}.forEach{s->
                val d=s.diameter/100;val orbit=s.angle*PI/180
                val x=(s.x-scene.width/2)/100+cos(orbit).toFloat()*d*.43f*s.radius
                val z=(s.y-scene.height/2)/100+sin(orbit).toFloat()*d*.43f*s.radius
                val angle=(90f-s.angle)*PI/180;val co=cos(angle).toFloat();val si=sin(angle).toFloat()
                val scale=d*(.72f+.28f*s.presence);val lift=(1-s.presence)*.028f
                for(lx in listOf(-.076f,.076f))for(lz in listOf(-.073f,.073f))for(ly in listOf(0f,.328f))
                    include(x+(co*lx+si*lz)*scale,lift+ly*scale,z+(-si*lx+co*lz)*scale)
            }
            // Centre the close-up vertically instead of shrinking it just to accommodate empty
            // floor below. This fades back to the fixed multi-table composition as tables appear.
            val centreY=if(minY.isFinite()&&maxY.isFinite())(minY+maxY)*.5f*single else 0f
            if(minX.isFinite())halfWidth=max(halfWidth,max(abs(minX),abs(maxX))*1.04f)
            if(minY.isFinite())halfHeight=max(halfHeight,max(abs(minY-centreY),abs(maxY-centreY))*1.04f)
            if(halfWidth/halfHeight>aspect)halfHeight=halfWidth/aspect else halfWidth=halfHeight*aspect
            Matrix.orthoM(projection,0,-halfWidth,halfWidth,centreY-halfHeight,centreY+halfHeight,1f,30f)
            Matrix.multiplyMM(vp,0,projection,0,view,0)
            val palette=palette(scene.theme);draws=0
            // Analytic Gaussian shadows have continuous feathered edges, independent of resolution.
            GLES20.glDepthMask(false)
            scene.tables.filter{it.presence>.002f}.forEach { t ->
                val x=(t.x-scene.width/2)/100;val z=(t.y-scene.height/2)/100;val d=t.diameter/100
                shadow(x+d*.04f,z+d*.07f,d*.36f,d*.34f,.23f*t.presence)
                shadow(x,z,d*.15f,d*.15f,.27f*t.presence)
            }
            scene.seats.filter{it.presence>.002f}.forEach { s ->
                val a=s.angle*PI/180;val d=s.diameter/100
                val x=(s.x-scene.width/2)/100+cos(a).toFloat()*d*.43f*s.radius
                val z=(s.y-scene.height/2)/100+sin(a).toFloat()*d*.43f*s.radius
                shadow(x+d*.014f,z+d*.014f,d*.12f,d*.115f,.25f*s.presence)
            }
            GLES20.glDepthMask(true)
            scene.tables.filter{it.presence>.002f}.forEach{drawTable(it,scene,palette)}
            scene.seats.filter{it.presence>.002f}.forEach{drawChair(it,scene,palette)}
            scene.seats.filter{it.presence>.002f}.forEach{drawPlaceSetting(it,scene,palette)}
            GLES20.glDepthMask(true);GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,0)
            checkGl("frame")
            check(EGL14.eglSwapBuffers(display,eglSurface)){"EGL frame presentation failed"}
            frames++
            val status=Dining3DStatus(true,frames,scene.seats.count{it.presence>.05f},scene.tables.count{it.presence>.05f},draws,GLES20.glGetString(GLES20.GL_RENDERER).orEmpty())
            statusRef.set(status)
            // Diagnostics are available every frame via status; callback only announces readiness.
            if(frames==1L)main.post{if(!closed.get())onStatus(status)}
        }catch(e:Throwable){if(!closed.get())fail(e)}
    }
    private fun drawTable(t:Table3D,scene:Dining3DScene,p:Palette) {
        val x=(t.x-scene.width/2)/100;val z=(t.y-scene.height/2)/100;val d=t.diameter/100
        val alpha=t.presence;val scale=.85f+.15f*alpha
        val base=base(x,0f,z,0f,d*scale)
        // Perimeter legs remain visible below the front rim at the elevated viewing angle.
        for(lx in listOf(-.153f,.153f))for(lz in listOf(-.153f,.153f)){
            part(base,"cylinder",lx,.117f,lz,.012f,.231f,.012f,p.frame,alpha)
            part(base,"sphere",lx,.006f,lz,.012f,.006f,.012f,p.frame,alpha)
        }
        part(base,"cylinder",0f,.237f,0f,.293f,.008f,.293f,p.frame,alpha)
        part(base,"tabletop",0f,.2535f,0f,.304f,.025f,.304f,p.tabletop,alpha)
        if(scene.theme!=DiningTheme.HOME&&scene.theme!=DiningTheme.PICNIC)
            part(base,"fineRing",0f,.266f,0f,.296f,.025f,.296f,p.trim,alpha)
        decorate(base,scene.theme,p,alpha)
    }
    private fun drawChair(s:Seat3D,scene:Dining3DScene,p:Palette) {
        val d=s.diameter/100;val a=s.angle*PI/180
        val x=(s.x-scene.width/2)/100+cos(a).toFloat()*d*.43f*s.radius
        val z=(s.y-scene.height/2)/100+sin(a).toFloat()*d*.43f*s.radius
        val alpha=s.presence;val base=base(x,(1-alpha)*.028f,z,90f-s.angle,d*(.72f+.28f*alpha))
        for(lx in listOf(-.050f,.050f))for(lz in listOf(-.048f,.048f)) {
            part(base,"cylinder",lx,.073f,lz,.007f,.142f,.007f,p.frame,alpha)
            part(base,"sphere",lx,.005f,lz,.008f,.005f,.008f,p.frame,alpha)
        }
        part(base,"cushion",0f,.144f,0f,.145f,.020f,.137f,p.frame,alpha)
        part(base,"cushion",0f,.160f,0f,.139f,.026f,.133f,p.fabric,alpha)
        // The chair faces inward. Its back curves around the outer edge of the cushion.
        for(lx in listOf(-.051f,.051f))part(base,"cylinder",lx,.202f,.045f,.0055f,.110f,.0055f,p.frame,alpha)
        part(base,"back",0f,.243f,.058f,.147f,.166f,.147f,p.trim,alpha)
        // The inner cream cushion is inset into the wooden shell; two nonintersecting surfaces.
        part(base,"back",0f,.244f,.047f,.132f,.147f,.132f,p.fabric,alpha)
    }
    private fun drawPlaceSetting(s:Seat3D,scene:Dining3DScene,p:Palette) {
        val d=s.diameter/100;val a=s.angle*PI/180;val alpha=s.presence
        val x=(s.x-scene.width/2)/100+cos(a).toFloat()*d*.222f
        val z=(s.y-scene.height/2)/100+sin(a).toFloat()*d*.222f
        val base=base(x,0f,z,90f-s.angle,d*(.72f+.28f*alpha))
        part(base,"cylinder",0f,.269f,0f,.034f,.005f,.034f,porcelain,alpha)
        part(base,"ring",0f,.273f,0f,.0335f,.027f,.0335f,white,alpha)
        part(base,"cylinder",0f,.273f,0f,.022f,.003f,.022f,porcelain,alpha)
        part(base,"cushion",.047f,.271f,0f,.018f,.003f,.045f,p.accent,alpha)
        part(base,"cylinder",-.047f,.274f,0f,.0017f,.043f,.0017f,silver,alpha,90f)
        part(base,"sphere",-.047f,.274f,-.024f,.005f,.0017f,.007f,silver,alpha)
        part(base,"cylinder",.060f,.274f,0f,.0017f,.048f,.0017f,silver,alpha,90f)
    }
    private fun decorate(base:FloatArray,theme:DiningTheme,p:Palette,alpha:Float) {
        val top=.267f
        when(theme) {
            DiningTheme.FESTIVE -> {
                for(x in listOf(-.046f,.046f)) {
                    part(base,"cylinder",x,top+.006f,0f,.024f,.011f,.024f,gold,alpha)
                    part(base,"sphere",x,top+.040f,0f,.027f,.035f,.027f,p.accent,alpha)
                    part(base,"ring",x,top+.061f,0f,.018f,.050f,.018f,gold,alpha)
                    part(base,"sphere",x,top+.082f,0f,.006f,.014f,.006f,gold,alpha)
                }
            }
            DiningTheme.BIRTHDAY -> {
                part(base,"cylinder",0f,top+.008f,0f,.075f,.010f,.075f,porcelain,alpha)
                part(base,"cylinder",0f,top+.034f,0f,.054f,.045f,.054f,white,alpha)
                part(base,"ring",0f,top+.054f,0f,.055f,.045f,.055f,p.accent,alpha)
                for(x in listOf(-.026f,0f,.026f)) {
                    part(base,"cylinder",x,top+.080f,0f,.003f,.044f,.003f,p.accent,alpha)
                    part(base,"sphere",x,top+.108f,0f,.0045f,.009f,.0045f,gold,alpha)
                }
            }
            DiningTheme.MOON -> {
                part(base,"cylinder",0f,top+.007f,0f,.077f,.009f,.077f,porcelain,alpha)
                part(base,"sphere",0f,top+.051f,0f,.041f,.041f,.022f,gold,alpha)
                part(base,"sphere",.020f,top+.061f,.016f,.038f,.038f,.012f,p.tabletop,alpha)
                for(x in listOf(-.051f,.051f))part(base,"cylinder",x,top+.019f,.030f,.014f,.020f,.014f,p.accent,alpha)
            }
            else -> {
                val vase=if(theme==DiningTheme.BUSINESS)p.frame else porcelain
                part(base,"sphere",0f,top+.031f,0f,.031f,.040f,.031f,vase,alpha)
                part(base,"cylinder",0f,top+.069f,0f,.018f,.027f,.018f,vase,alpha)
                val leaf=Material(floatArrayOf(.35f,.48f,.41f),.62f,0f,2f)
                repeat(7){i->
                    val angle=2*PI*i/7;val x=cos(angle).toFloat()*.028f;val z=sin(angle).toFloat()*.028f
                    part(base,"sphere",x,top+.098f+(i%2)*.012f,z,.011f,.025f,.011f,if(theme==DiningTheme.BUSINESS)white else leaf,alpha)
                }
                if(theme==DiningTheme.PICNIC)part(base,"cushion",0f,top+.001f,0f,.16f,.002f,.12f,p.accent,alpha)
            }
        }
    }
    private fun palette(theme:DiningTheme):Palette {
        fun m(r:Float,g:Float,b:Float,rough:Float=.5f,metal:Float=0f,kind:Float=0f)=Material(floatArrayOf(r,g,b),rough,metal,kind)
        return when(theme) {
            DiningTheme.FESTIVE->Palette(m(.94f,.92f,.88f,.50f,kind=1f),m(.78f,.36f,.31f,.62f,kind=1f),m(.51f,.36f,.29f,.40f),gold,m(.79f,.25f,.22f,.36f))
            DiningTheme.BUSINESS->Palette(m(.91f,.93f,.95f,.28f),m(.24f,.32f,.40f,.50f,kind=1f),m(.37f,.43f,.48f,.27f,.65f),gold,m(.30f,.39f,.48f,.61f,kind=1f))
            DiningTheme.BIRTHDAY->Palette(m(.94f,.94f,.97f,.43f),m(.65f,.72f,.83f,.62f,kind=1f),silver,m(.72f,.77f,.84f,.35f,.35f),m(.80f,.68f,.75f,.61f,kind=1f))
            DiningTheme.MOON->Palette(m(.96f,.94f,.89f,.45f),m(.71f,.65f,.48f,.60f,kind=1f),m(.53f,.48f,.36f,.38f),gold,m(.73f,.60f,.37f,.53f))
            DiningTheme.PICNIC->Palette(m(.90f,.91f,.85f,.61f,kind=2f),m(.47f,.63f,.55f,.65f,kind=1f),m(.57f,.56f,.48f,.45f),m(.62f,.73f,.65f,.40f),m(.59f,.71f,.61f,.70f,kind=1f))
            else->Palette(m(.88f,.76f,.60f,.43f,kind=3f),m(.95f,.91f,.84f,.76f,kind=1f),m(.49f,.34f,.23f,.43f,kind=3f),m(.67f,.48f,.32f,.39f,kind=3f),m(.51f,.66f,.57f,.67f,kind=1f))
        }
    }
    private fun base(x:Float,y:Float,z:Float,rotation:Float,scale:Float):FloatArray=FloatArray(16).also{
        Matrix.setIdentityM(it,0);Matrix.translateM(it,0,x,y,z);Matrix.rotateM(it,0,rotation,0f,1f,0f);Matrix.scaleM(it,0,scale,scale,scale)
    }
    private fun part(base:FloatArray,mesh:String,x:Float,y:Float,z:Float,sx:Float,sy:Float,sz:Float,material:Material,alpha:Float,rotateX:Float=0f) {
        System.arraycopy(base,0,model,0,16);Matrix.translateM(model,0,x,y,z)
        if(rotateX!=0f)Matrix.rotateM(model,0,rotateX,1f,0f,0f)
        Matrix.scaleM(model,0,sx,sy,sz)
        val gpu=meshes.getValue(mesh);GLES20.glUseProgram(materialProgram)
        Matrix.multiplyMM(mvp,0,vp,0,model,0)
        check(Matrix.invertM(inverse,0,model,0)){"Noninvertible 3D transform"}
        // Normal matrix = inverse transpose of model. Nonuniform seat/leg scales stay correct.
        for(c in 0..2)for(r in 0..2)normal[c*3+r]=inverse[r*4+c]
        GLES20.glUniformMatrix4fv(uniform(materialProgram,"uMvp"),1,false,mvp,0)
        GLES20.glUniformMatrix4fv(uniform(materialProgram,"uModel"),1,false,model,0)
        GLES20.glUniformMatrix3fv(uniform(materialProgram,"uNormal"),1,false,normal,0)
        GLES20.glUniform3fv(uniform(materialProgram,"uBase"),1,material.rgb,0)
        GLES20.glUniform3fv(uniform(materialProgram,"uCamera"),1,camera,0)
        GLES20.glUniform1f(uniform(materialProgram,"uRoughness"),material.roughness)
        GLES20.glUniform1f(uniform(materialProgram,"uMetal"),material.metal)
        GLES20.glUniform1f(uniform(materialProgram,"uKind"),material.kind)
        GLES20.glUniform1f(uniform(materialProgram,"uAlpha"),alpha)
        GLES20.glDepthMask(alpha>.98f)
        bind(gpu,materialProgram,true);GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,gpu.count);draws++
    }
    private fun shadow(x:Float,z:Float,sx:Float,sz:Float,alpha:Float) {
        Matrix.setIdentityM(model,0);Matrix.translateM(model,0,x,.001f,z);Matrix.scaleM(model,0,sx,1f,sz)
        Matrix.multiplyMM(mvp,0,vp,0,model,0);GLES20.glUseProgram(shadowProgram)
        GLES20.glUniformMatrix4fv(uniform(shadowProgram,"uMvp"),1,false,mvp,0)
        GLES20.glUniform1f(uniform(shadowProgram,"uAlpha"),alpha)
        val gpu=meshes.getValue("shadow");bind(gpu,shadowProgram,false);GLES20.glDrawArrays(GLES20.GL_TRIANGLES,0,gpu.count);draws++
    }
    private val locations=HashMap<String,Int>()
    private fun uniform(program:Int,name:String):Int=locations.getOrPut("$program:$name"){GLES20.glGetUniformLocation(program,name)}
    private fun bind(mesh:GpuMesh,program:Int,normals:Boolean) {
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER,mesh.buffer)
        val p=GLES20.glGetAttribLocation(program,"aPosition");GLES20.glEnableVertexAttribArray(p);GLES20.glVertexAttribPointer(p,3,GLES20.GL_FLOAT,false,24,0)
        if(normals){val n=GLES20.glGetAttribLocation(program,"aNormal");GLES20.glEnableVertexAttribArray(n);GLES20.glVertexAttribPointer(n,3,GLES20.GL_FLOAT,false,24,12)}
    }
    private fun program(vertex:String,fragment:String):Int {
        fun shader(type:Int,source:String):Int {
            val id=GLES20.glCreateShader(type);GLES20.glShaderSource(id,source);GLES20.glCompileShader(id)
            val compiled=IntArray(1);GLES20.glGetShaderiv(id,GLES20.GL_COMPILE_STATUS,compiled,0)
            if(compiled[0]==0){val reason=GLES20.glGetShaderInfoLog(id);GLES20.glDeleteShader(id);error(reason)}
            return id
        }
        val v=shader(GLES20.GL_VERTEX_SHADER,vertex);val f=try{shader(GLES20.GL_FRAGMENT_SHADER,fragment)}catch(e:Throwable){GLES20.glDeleteShader(v);throw e}
        val id=GLES20.glCreateProgram();GLES20.glAttachShader(id,v);GLES20.glAttachShader(id,f);GLES20.glLinkProgram(id)
        GLES20.glDeleteShader(v);GLES20.glDeleteShader(f)
        val linked=IntArray(1);GLES20.glGetProgramiv(id,GLES20.GL_LINK_STATUS,linked,0)
        if(linked[0]==0){val reason=GLES20.glGetProgramInfoLog(id);GLES20.glDeleteProgram(id);error(reason)}
        return id
    }
    private fun checkGl(stage:String){val error=GLES20.glGetError();check(error==GLES20.GL_NO_ERROR){"GL $stage error 0x${error.toString(16)}"}}
    private fun fail(error:Throwable) {
        val message=error.message?:error.javaClass.simpleName
        statusRef.set(statusRef.get().copy(ready=false,lastError=message))
        releaseGL()
        main.post{if(!closed.get()){onStatus(statusRef.get());onFailure(message)}}
    }
    private fun releaseGL() {
        statusRef.set(statusRef.get().copy(ready=false))
        if(display!=EGL14.EGL_NO_DISPLAY) {
            if(context!=EGL14.EGL_NO_CONTEXT&&eglSurface!=EGL14.EGL_NO_SURFACE)EGL14.eglMakeCurrent(display,eglSurface,eglSurface,context)
            meshes.values.forEach{GLES20.glDeleteBuffers(1,intArrayOf(it.buffer),0)};meshes.clear();locations.clear()
            if(materialProgram!=0)GLES20.glDeleteProgram(materialProgram)
            if(shadowProgram!=0)GLES20.glDeleteProgram(shadowProgram)
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
            if(eglSurface!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,eglSurface)
            if(context!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,context)
            releaseDisplay(display);EGL14.eglReleaseThread()
        }
        window?.release();window=null
        display=EGL14.EGL_NO_DISPLAY;context=EGL14.EGL_NO_CONTEXT;eglSurface=EGL14.EGL_NO_SURFACE
        materialProgram=0;shadowProgram=0
    }
    companion object {
        // Multiple Compose surfaces can coexist, for example beneath a people-edit sheet.
        // eglTerminate is process-wide for a display, so only the final owner may call it.
        private val displayLock=Any()
        private var sharedDisplay:EGLDisplay=EGL14.EGL_NO_DISPLAY
        private var displayUsers=0
        private fun acquireDisplay():EGLDisplay=synchronized(displayLock) {
            if(displayUsers==0){
                val candidate=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                check(candidate!=EGL14.EGL_NO_DISPLAY){"EGL display unavailable"}
                val version=IntArray(2)
                check(EGL14.eglInitialize(candidate,version,0,version,1)){"EGL initialize failed"}
                sharedDisplay=candidate
            }
            displayUsers++
            sharedDisplay
        }
        private fun releaseDisplay(owner:EGLDisplay)=synchronized(displayLock) {
            if(owner==sharedDisplay&&displayUsers>0){
                displayUsers--
                if(displayUsers==0){EGL14.eglTerminate(sharedDisplay);sharedDisplay=EGL14.EGL_NO_DISPLAY}
            }
        }
        private const val VERTEX="""
            attribute vec3 aPosition; attribute vec3 aNormal;
            uniform mat4 uMvp; uniform mat4 uModel; uniform mat3 uNormal;
            varying vec3 vWorld; varying vec3 vNormal;
            void main(){vWorld=(uModel*vec4(aPosition,1.0)).xyz;vNormal=normalize(uNormal*aNormal);gl_Position=uMvp*vec4(aPosition,1.0);}
        """
        // Cook-Torrance GGX microfacet specular, Schlick Fresnel, Smith geometry + soft studio fills.
        // This is a procedural physical material; it does not claim HDR environment maps or path tracing.
        private const val MATERIAL_FRAGMENT="""
            precision highp float;
            varying vec3 vWorld; varying vec3 vNormal;
            uniform vec3 uBase; uniform vec3 uCamera;
            uniform float uRoughness; uniform float uMetal; uniform float uAlpha; uniform float uKind;
            const float PI=3.14159265;
            vec3 light(vec3 N,vec3 V,vec3 L,vec3 albedo,vec3 f0,float strength){
                vec3 H=normalize(V+L);float nv=max(dot(N,V),0.001);float nl=max(dot(N,L),0.0);float nh=max(dot(N,H),0.0);float vh=max(dot(V,H),0.0);
                float a=uRoughness*uRoughness;float a2=a*a;float den=nh*nh*(a2-1.0)+1.0;
                float D=a2/(PI*den*den+0.0001);float k=(uRoughness+1.0)*(uRoughness+1.0)/8.0;
                float G=(nv/(nv*(1.0-k)+k))*(nl/(nl*(1.0-k)+k));
                vec3 F=f0+(1.0-f0)*pow(1.0-vh,5.0);vec3 spec=D*G*F/max(4.0*nv*nl,0.001);
                vec3 diffuse=(1.0-F)*(1.0-uMetal)*albedo/PI;
                return (diffuse+spec)*nl*strength;
            }
            void main(){
                vec3 N=normalize(vNormal);vec3 V=normalize(uCamera-vWorld);
                if(dot(N,V)<0.0)N=-N;
                vec3 base=uBase;
                if(uKind>0.5&&uKind<1.5){float weave=sin(vWorld.x*360.0)*sin(vWorld.z*360.0);base*=1.0+weave*0.016;}
                                if(uKind>2.5){
                    float grain=sin(vWorld.x*57.0+sin(vWorld.z*5.0)*1.7+sin(vWorld.x*7.0)*0.4);
                    float fine=sin(vWorld.x*235.0+sin(vWorld.z*7.0)*2.8);
                    float plank=pow(0.5+0.5*sin(vWorld.x*10.5),28.0);
                    base*=1.0+grain*0.055+fine*0.025-plank*0.045;
                }
                vec3 albedo=pow(base,vec3(2.2));vec3 f0=mix(vec3(0.04),albedo,uMetal);
                float hemisphere=0.56+0.18*max(N.y,0.0);
                vec3 colour=albedo*hemisphere*(1.0-uMetal*0.5);
                colour+=light(N,V,normalize(vec3(-0.65,1.0,0.55)),albedo,f0,2.1);
                colour+=light(N,V,normalize(vec3(0.75,0.55,-0.7)),albedo,f0,0.75);
                colour=colour/(colour+vec3(0.57));
                gl_FragColor=vec4(pow(colour,vec3(1.0/2.2)),uAlpha);
            }
        """
        private const val SHADOW_VERTEX="""
            attribute vec3 aPosition;uniform mat4 uMvp;varying vec2 vUv;
            void main(){vUv=aPosition.xz;gl_Position=uMvp*vec4(aPosition,1.0);}
        """
        private const val SHADOW_FRAGMENT="""
            precision mediump float;varying vec2 vUv;uniform float uAlpha;
            void main(){float r=dot(vUv,vUv);float a=exp(-r*4.0)*(1.0-smoothstep(0.65,1.6,r))*uAlpha;gl_FragColor=vec4(0.35,0.40,0.43,a);}
        """
    }
}








