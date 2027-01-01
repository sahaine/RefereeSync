package uk.co.refereesync;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Read-only, per-export content URI. Access is granted only to the chosen sharing app. */
public final class LogProvider extends ContentProvider {
    public static final String AUTH="uk.co.refereesync.prototype.logs";
    public static Uri uri(File f){return new Uri.Builder().scheme("content").authority(AUTH).appendPath(f.getName()).build();}
    @Override public boolean onCreate(){return true;}
    /** Write a private, immutable export before granting a recipient read access. */
    public static File writeHtml(android.content.Context context,String html)throws IOException{
        File dir=new File(context.getCacheDir(),"log-exports");
        if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("Cannot create export directory");
        File file=new File(dir,"referee-sync-"+java.util.UUID.randomUUID()+".html");
        try(Writer out=new OutputStreamWriter(new FileOutputStream(file),java.nio.charset.StandardCharsets.UTF_8)){
            out.write(html);
        }catch(IOException e){file.delete();throw e;}
        return file;
    }
    private String name(Uri uri)throws FileNotFoundException{
        if(!AUTH.equals(uri.getAuthority())||uri.getPathSegments().size()!=1)throw new FileNotFoundException();
        String name=uri.getLastPathSegment();
        if(name==null||!name.matches("referee-sync-[0-9a-f-]{36}\\.(txt|html)"))throw new FileNotFoundException();
        return name;
    }
    private File resolve(Uri uri)throws FileNotFoundException{
        String name=name(uri);
        File f=new File(new File(getContext().getCacheDir(),"log-exports"),name);
        if(!f.isFile())throw new FileNotFoundException();return f;
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException("Read only");
        return ParcelFileDescriptor.open(resolve(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri){
        try{return name(uri).endsWith(".html")?"text/html":"text/plain";}
        catch(FileNotFoundException e){return null;}
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort){
        try{
            File f=resolve(uri);String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
            MatrixCursor c=new MatrixCursor(cols,1);Object[] values=new Object[cols.length];
            for(int i=0;i<cols.length;i++){
                if(OpenableColumns.DISPLAY_NAME.equals(cols[i]))values[i]=f.getName();
                else if(OpenableColumns.SIZE.equals(cols[i]))values[i]=f.length();
            }c.addRow(values);return c;
        }catch(FileNotFoundException ex){return null;}
    }
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
