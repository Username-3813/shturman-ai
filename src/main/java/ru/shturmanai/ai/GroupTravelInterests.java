package ru.shturmanai.ai;

import ru.shturmanai.exception.BadRequestException;
import java.util.*;
import ru.shturmanai.ai.TravelerPreferences.Category;

/** Общее планирование: только агрегированные голоса и ограниченный порядок поиска, без идентификаторов участников. */
public record GroupTravelInterests(Hints hints,List<Category> searchOrder) {
    public static final GroupTravelInterests EMPTY=new GroupTravelInterests(new Hints(0,List.of()),List.of());

    public record Selection(List<Category> liked,List<Category> disliked) {
        public Selection validated() {
            var a=check(liked);var b=check(disliked);
            if(a.isEmpty() && b.isEmpty()) throw new BadRequestException("Укажи категории или удали своё предложение");
            if(a.stream().anyMatch(b::contains)) throw new BadRequestException("Категория не может быть одновременно желательной и нежелательной");
            return new Selection(a,b);
        }
        private static List<Category> check(List<Category> values) {
            if(values==null) return List.of();
            if(values.size()>8 || values.stream().anyMatch(Objects::isNull) || new HashSet<>(values).size()!=values.size())
                throw new BadRequestException("Не более восьми уникальных категорий в списке");
            return List.copyOf(values);
        }
    }

    public record Tally(Category category,int likes,int dislikes) {}
    public record Hints(int contributors,List<Tally> categories) {}
    public boolean isEmpty() { return hints.contributors()==0; }

    /** Вход упорядочен по членству. Каждому голосующему по одной позиции за проход. */
    public static GroupTravelInterests aggregate(List<Selection> votes) {
        if(votes.isEmpty()) return EMPTY;
        Map<Category,Integer> likes=new EnumMap<>(Category.class),dislikes=new EnumMap<>(Category.class);
        LinkedHashSet<Category> queries=new LinkedHashSet<>();
        for(var vote:votes) {
            for(var c:vote.liked()) likes.merge(c,1,Integer::sum);
            for(var c:vote.disliked()) dislikes.merge(c,1,Integer::sum);
        }
        for(int i=0;i<8;i++) for(var vote:votes) if(i<vote.liked().size()) queries.add(vote.liked().get(i));
        List<Tally> tallies=new ArrayList<>();
        for(var c:Category.values()) if(likes.containsKey(c)||dislikes.containsKey(c))
            tallies.add(new Tally(c,likes.getOrDefault(c,0),dislikes.getOrDefault(c,0)));
        return new GroupTravelInterests(new Hints(votes.size(),List.copyOf(tallies)),List.copyOf(queries));
    }

    /** Прежний предел оплачиваемого поиска. Чередуем пожелания владельца и участников. */
    public List<String> queryPhrases(List<String> owner) {
        var first=new LinkedHashSet<String>();
        if(owner!=null) for(String value:owner) if(value!=null && !value.isBlank()) {
            var s=value.strip().toLowerCase(Locale.ROOT);
            first.add(s.substring(0,Math.min(100,s.length())));
        }
        if(first.isEmpty()) first.addAll(List.of("достопримечательности","музеи","парки"));
        var result=new LinkedHashSet<String>();
        var a=first.iterator();var b=searchOrder.iterator();
        while(result.size()<6 && (a.hasNext()||b.hasNext())) {
            if(a.hasNext()) result.add(a.next());
            if(result.size()<6 && b.hasNext()) result.add(b.next().label());
        }
        return List.copyOf(result);
    }

    /** Мягкая оценка по совпадениям названий и рубрик; не подтверждает категорию или доступность. */
    public double score(String name,List<String> rubrics) {
        if(isEmpty()) return 0.5;
        String text=(name+" "+String.join(" ",rubrics==null?List.of():rubrics)).toLowerCase(Locale.ROOT).replace('ё','е');
        double sum=0;
        for(var tally:hints.categories()) if(matches(tally.category(),text))
            sum+=(double)(tally.likes()-tally.dislikes())/hints.contributors();
        return 0.5+0.5*Math.max(-1,Math.min(1,sum));
    }
    private static boolean matches(Category category,String text) {
        String[] stems=switch(category) {
            case HISTORY -> new String[]{"истор","памятник","краевед"};
            case MUSEUMS -> new String[]{"музе","экспозици"};
            case ARCHITECTURE -> new String[]{"архитект","собор","кремл","усадьб"};
            case NATURE -> new String[]{"природ","заповед","ботаническ","озер"};
            case PARKS -> new String[]{"парк","сквер","сад"};
            case ART -> new String[]{"искусств","галере","выстав","театр"};
            case FAMILY -> new String[]{"семейн","детск","аквариум","зоопарк"};
            case FOOD -> new String[]{"ресторан","кафе","кухн","гастроном"};
            case EVENTS -> new String[]{"мероприяти","концерт","фестивал","афиш"};
            case SHOPPING -> new String[]{"торгов","магазин","шопинг"};
            case ACTIVE_RECREATION -> new String[]{"активн","спортив","прокат","скалодром"};
            case WALKS -> new String[]{"прогул","набережн","пешеход","бульвар"};
            case SCIENCE -> new String[]{"наук","техник","планетари","интерактивн"};
        };
        return Arrays.stream(stems).anyMatch(text::contains);
    }
}
