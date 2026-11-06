package com.yanxu.android.ui.records

import android.content.*
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

object TicketExport {
    fun file(context:Context,mealId:Long,revision:Long,bitmap:Bitmap):File {
        val dir=File(context.cacheDir,"meal-tickets").apply{mkdirs()}
        // Remove only our old exports, retaining recent files for receiving apps.
        dir.listFiles()?.filter{it.lastModified()<System.currentTimeMillis()-7*86400000L}?.forEach{it.delete()}
        val target=File(dir,"yanxu-$mealId-v$revision.png")
        val temp=File(dir,"yanxu-$mealId-v$revision.tmp")
        temp.outputStream().use{check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)){"生成图片失败"}}
        check(temp.renameTo(target) || runCatching{temp.copyTo(target,overwrite=true);temp.delete();true}.getOrDefault(false)){"保存导出文件失败"}
        return target
    }
    fun save(context:Context,file:File):Uri {
        val values=ContentValues().apply{
            put(MediaStore.Images.Media.DISPLAY_NAME,file.name);put(MediaStore.Images.Media.MIME_TYPE,"image/png")
            if(Build.VERSION.SDK_INT>=29){put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/宴序");put(MediaStore.Images.Media.IS_PENDING,1)}
            else {
                val dir=File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),"宴序").apply{mkdirs()}
                @Suppress("DEPRECATION") put(MediaStore.Images.Media.DATA,File(dir,"${System.currentTimeMillis()}-${file.name}").absolutePath)
            }
        }
        val resolver=context.contentResolver
        val uri=resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: error("无法创建相册图片")
        try {
            resolver.openOutputStream(uri)?.use{out->file.inputStream().use{it.copyTo(out)}} ?: error("无法写入相册")
            if(Build.VERSION.SDK_INT>=29)resolver.update(uri,ContentValues().apply{put(MediaStore.Images.Media.IS_PENDING,0)},null,null)
            return uri
        }catch(e:Exception){resolver.delete(uri,null,null);throw e}
    }
    fun share(context:Context,file:File) {
        val uri=FileProvider.getUriForFile(context,"${context.packageName}.meal-tickets",file)
        val intent=Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM,uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply{clipData=ClipData.newRawUri("像素饭票",uri)}
        context.startActivity(Intent.createChooser(intent,"分享饭票"))
    }
}
