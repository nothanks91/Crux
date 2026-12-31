package com.acloud.newinterface;

import android.os.BadParcelableException;
import android.os.Parcel;
import android.os.Parcelable;

import com.crux.launcher.NwdMusic;

/**
 * 2.56.1 (Jeffer, pantalla NWD K2401): SOPORTE A UNA PANTALLA. La «Música» de fábrica {@code com.nwd.android.music.ui}
 * mete en cada aviso de canción un objeto suyo con este nombre exacto. Android necesita encontrar una clase con el
 * mismo nombre para poder abrir el aviso; sin ella lanza un error y el aviso ENTERO se pierde (título, artista y estado).
 * Por eso esta clase vive en este paquete y no en el de StradaOS: es solo el «molde» para leer esos datos, en el mismo
 * orden en que los escribe esa app.
 *
 * En cualquier pantalla sin esa app se comporta como si la clase no existiera: el mismo error de siempre
 * ({@link BadParcelableException}) y el aviso se ignora igual que antes de la 2.56.1.
 */
public class MusicBean implements Parcelable {
    public final String id, data, size, artist, albumId, displayName, title, duration;
    public final int type;
    public final String album, parentPath;

    private MusicBean(Parcel p) {
        id = p.readString();
        data = p.readString();
        size = p.readString();
        artist = p.readString();
        albumId = p.readString();
        displayName = p.readString();
        title = p.readString();
        duration = p.readString();
        type = p.readInt();
        album = p.readString();
        parentPath = p.readString();
        p.readString();   // TEMP_ARTIST
        p.readString();   // TEMP_ALBUM
    }

    public static final Parcelable.Creator<MusicBean> CREATOR = new Parcelable.Creator<MusicBean>() {
        public MusicBean createFromParcel(Parcel p) {
            if (!NwdMusic.present) throw new BadParcelableException("com.acloud.newinterface.MusicBean");
            return new MusicBean(p);
        }
        public MusicBean[] newArray(int n) { return new MusicBean[n]; }
    };

    @Override public int describeContents() { return 0; }

    /** StradaOS solo lee estos datos; se escribe igual que la app de fábrica por si Android copia el aviso. */
    @Override public void writeToParcel(Parcel p, int flags) {
        p.writeString(id);
        p.writeString(data);
        p.writeString(size);
        p.writeString(artist);
        p.writeString(albumId);
        p.writeString(displayName);
        p.writeString(title);
        p.writeString(duration);
        p.writeInt(type);
        p.writeString(album);
        p.writeString(parentPath);
        p.writeString(null);
        p.writeString(null);
    }
}
