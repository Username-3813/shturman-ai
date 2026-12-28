package ru.shturmanai.ai;


/** Immutable server-side configuration; also stored in the generation request snapshot. */
public record PlannerProfile(long version, Parameters parameters) {
    public static final PlannerProfile DEFAULT = new PlannerProfile(1,
            new Parameters(new Weights(30,15,10,15,10,10,5,5),5,ReviewNormalization.LOG_MAX,
                    new Limits(5,20,30),new Limits(7,10,45),new Limits(10,5,60)));

    public PlannerProfile {
        if (version<1 || parameters==null) throw new IllegalArgumentException("Invalid planner profile");
    }

    public enum ReviewNormalization { LINEAR_MAX, LOG_MAX }

    public record Weights(Integer interests,Integer rating,Integer reviews,Integer proximity,
                          Integer budget,Integer group,Integer diversity,Integer season) {
        public Weights {
            Integer[] values={interests,rating,reviews,proximity,budget,group,diversity,season};
            int sum=0;
            for (Integer n:values) {
                if(n==null || n<0 || n>100) throw new IllegalArgumentException("Вес должен быть целым числом 0–100");
                sum+=n;
            }
            if(sum!=100) throw new IllegalArgumentException("Сумма весов должна быть равна 100");
        }
    }

    public record Limits(Integer maxPointsPerDay,Integer bufferMinutes,Integer maxTransferMinutes) {
        public Limits {
            if(maxPointsPerDay==null || maxPointsPerDay<1 || maxPointsPerDay>14
                    || bufferMinutes==null || bufferMinutes<0 || bufferMinutes>60
                    || maxTransferMinutes==null || maxTransferMinutes<5 || maxTransferMinutes>120)
                throw new IllegalArgumentException("Недопустимые параметры темпа");
        }
        public PacePolicy policy() {return new PacePolicy(maxPointsPerDay,bufferMinutes,maxTransferMinutes);}
    }

    public record Parameters(Weights weights,Integer smoothingK,ReviewNormalization reviewNormalization,
                             Limits slow,Limits moderate,Limits intense,FamilyRules family) {
        public Parameters(Weights weights,Integer smoothingK,ReviewNormalization reviewNormalization,
                          Limits slow,Limits moderate,Limits intense) {
            this(weights,smoothingK,reviewNormalization,slow,moderate,intense,FamilyRules.DEFAULT);
        }
        public Parameters {
            if(family==null) family=FamilyRules.DEFAULT;
            if(weights==null || smoothingK==null || smoothingK<1 || smoothingK>100
                    || reviewNormalization==null || slow==null || moderate==null || intense==null)
                throw new IllegalArgumentException("Укажи все параметры профиля; k от 1 до 100");
            if(slow.maxPointsPerDay()>moderate.maxPointsPerDay() || moderate.maxPointsPerDay()>intense.maxPointsPerDay()
                    || slow.bufferMinutes()<moderate.bufferMinutes() || moderate.bufferMinutes()<intense.bufferMinutes()
                    || slow.maxTransferMinutes()>moderate.maxTransferMinutes()
                    || moderate.maxTransferMinutes()>intense.maxTransferMinutes())
                throw new IllegalArgumentException("Параметры темпов должны следовать от спокойного к насыщенному");
        }
    }

    public PacePolicy policy(Pace pace,PacePolicy individual) {
        return switch(pace==null?Pace.MODERATE:pace.normalized()) {
            case SLOW -> parameters.slow().policy();
            case INTENSE -> parameters.intense().policy();
            case INDIVIDUAL -> individual==null?parameters.moderate().policy():individual;
            default -> parameters.moderate().policy();
        };
    }
}
