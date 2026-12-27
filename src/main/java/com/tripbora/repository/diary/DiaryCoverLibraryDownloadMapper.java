package com.tripbora.repository.diary;

import com.tripbora.model.DiaryCoverLibraryDownload;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DiaryCoverLibraryDownloadMapper {

    int insertIgnore(DiaryCoverLibraryDownload download);
}
