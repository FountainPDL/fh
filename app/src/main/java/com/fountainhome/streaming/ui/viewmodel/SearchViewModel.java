package com.fountainhome.streaming.ui.viewmodel;
import android.app.Application;
import androidx.annotation.NonNull;
import androidx.lifecycle.*;
import com.fountainhome.streaming.anime.AniListClient;
import com.fountainhome.streaming.api.*;
import java.util.*;
import retrofit2.*;

/** Search that keeps going: every call to loadMore() fetches the next page of movies and TV (anime is left to the Anime tab). */
public class SearchViewModel extends AndroidViewModel {
    private final MutableLiveData<List<ContentItem>> results = new MutableLiveData<>();
    private final MutableLiveData<Boolean> loading = new MutableLiveData<>(false);
    private final List<ContentItem> all = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    private String query = "";
    private int page = 0, gen = 0;
    private boolean tmdbMore = true, animeMore = true, busy = false;

    public SearchViewModel(@NonNull Application app) { super(app); }

    private static final java.util.regex.Pattern EP = java.util.regex.Pattern.compile(
        "(?i)(\\bS\\d{1,2}\\s?E\\d{1,3}\\b|\\bepisode\\s*\\d+\\b|\\bep\\.?\\s*\\d+\\b|\\bE\\d{1,3}\\s*[:\\-]|\\b\\d+x\\d{1,3}\\b)");
    private static final java.util.regex.Pattern SEASON = java.util.regex.Pattern.compile(
        "(?i)[:\\-\\u2013(]\\s*(season|series|saison|staffel|temporada|stagione)\\s*\\d+\\b|\\b(season|saison|staffel|temporada)\\s*\\d+\\s*(episode|ep)\\b|\\b(S\\d{1,2})\\s*$");
    /** Single episodes and seasons that show up as their own entries and have no video of their own. */
    static boolean isPart(String title, boolean checkSeasons) {
        if (title == null) return false;
        return EP.matcher(title).find() || (checkSeasons && SEASON.matcher(title).find());
    }

    public void search(String q) {
        if (q.equals(query) && (busy || !all.isEmpty())) return;
        query = q; gen++; page = 0; tmdbMore = true; animeMore = false;   // general search is movies and TV only; anime is searched in the Anime tab busy = false;
        all.clear(); seen.clear();
        loadMore();
        results.setValue(new ArrayList<>());
    }

    public boolean hasMore() { return tmdbMore || animeMore; }
    public boolean isBusy() { return busy; }

    public void loadMore() {
        if (busy || !hasMore() || query.isEmpty()) return;
        busy = true; loading.postValue(true);
        final int g = gen, p = page + 1;
        final List<ContentItem> got = new ArrayList<>();
        final int[] pending = { (tmdbMore ? 1 : 0) + (animeMore ? 1 : 0) };
        final Runnable done = () -> {
            synchronized (pending) {
                if (--pending[0] > 0) return;
            }
            if (g != gen) return;
            page = p;
            for (ContentItem ci : got) {
                String k = ci.mediaType + ":" + ci.id;
                if (seen.add(k)) all.add(ci);
            }
            busy = false; loading.postValue(false);
            results.postValue(new ArrayList<>(all));
            // an empty page with more pages still left: keep going so the list never stalls
            if (got.isEmpty() && hasMore()) loadMore();
        };
        if (tmdbMore) {
            TMDBClient.get().search(query, p).enqueue(new Callback<Models.PagedResponse<Models.SearchResult>>() {
                public void onResponse(@NonNull Call<Models.PagedResponse<Models.SearchResult>> c, @NonNull Response<Models.PagedResponse<Models.SearchResult>> r) {
                    if (g == gen) {
                        Models.PagedResponse<Models.SearchResult> body = r.body();
                        if (r.isSuccessful() && body != null) {
                            synchronized (got) {
                                if (body.results != null) for (Models.SearchResult sr : body.results) {
                                    if ("person".equals(sr.media_type)) continue;
                                    if (isPart(sr.title != null ? sr.title : sr.name, true)) continue;
                                    ContentItem ci = new ContentItem();
                                    ci.id = sr.id; ci.title = sr.title; ci.name = sr.name; ci.posterPath = sr.poster_path;
                                    ci.mediaType = sr.media_type != null ? sr.media_type : "movie"; ci.rating = sr.vote_average;
                                    got.add(ci);
                                }
                            }
                            tmdbMore = p < body.total_pages;
                        } else tmdbMore = false;
                    }
                    done.run();
                }
                public void onFailure(@NonNull Call<Models.PagedResponse<Models.SearchResult>> c, @NonNull Throwable t) {
                    if (g == gen) tmdbMore = false;
                    done.run();
                }
            });
        }
        if (animeMore) {
            AniListClient.search(query, p, new AniListClient.Callback<List<AniListClient.AnimeItem>>() {
                public void onSuccess(List<AniListClient.AnimeItem> r) {
                    if (g == gen) {
                        synchronized (got) {
                            for (AniListClient.AnimeItem a : r) {
                                if ("MUSIC".equals(a.format) || isPart(a.displayTitle(), false)) continue;
                                ContentItem ci = new ContentItem();
                                ci.id = a.id; ci.mediaType = "anime"; ci.title = a.displayTitle();
                                ci.posterPath = a.coverImage; ci.backdropPath = a.bannerImage;
                                ci.rating = a.averageScore / 10.0; ci.isAnime = true;
                                got.add(ci);
                            }
                        }
                        animeMore = r.size() >= 20;
                    }
                    done.run();
                }
                public void onError(String e) {
                    if (g == gen) animeMore = false;
                    done.run();
                }
            });
        }
    }

    public LiveData<List<ContentItem>> getResults() { return results; }
    public LiveData<Boolean> getLoading() { return loading; }
}
